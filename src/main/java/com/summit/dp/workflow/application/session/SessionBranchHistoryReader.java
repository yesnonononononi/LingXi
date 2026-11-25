package com.summit.dp.workflow.application.session;

import com.summit.core.agent.Execution;
import com.summit.core.conversation.message.Message;
import com.summit.dp.session.application.convert.TurnViewAssembler;
import com.summit.dp.session.application.service.ModelContextService;
import com.summit.dp.session.domain.model.SessionMessage;
import com.summit.dp.session.domain.repo.MessageRepository;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.toolcall.domain.model.ToolCall;
import com.summit.dp.toolcall.domain.repo.ToolCallRepository;
import com.summit.dp.turn.application.service.ChatTurnService;
import com.summit.dp.turn.domain.model.ChatTurn;
import com.summit.dp.workflow.application.filerecord.BranchFileRecordScope;
import com.summit.dp.workflow.infrastructure.harness.LocalExecutionRepository;
import com.summit.dp.workflow.infrastructure.tools.file.record.FileRecord;
import com.summit.dp.workflow.infrastructure.tools.file.record.FileRecordStore;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 读出分叉要复制的全部历史。
 *
 * <p><b>纯读，不开事务</b>：这里可能读到几百轮消息与文件差异，把它塞进写入事务会让持锁时间
 * 随会话规模线性增长。读写分成两段，写入只承担插入。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SessionBranchHistoryReader {

    private final ChatTurnService chatTurnService;
    private final MessageRepository messageRepository;
    private final ToolCallRepository toolCallRepository;
    private final FileRecordStore fileRecordStore;
    private final LocalExecutionRepository localExecutionRepository;
    /** 会话当前上下文：从最新一轮分叉时它才是分叉点的真实上下文（含 {@code /compact} 结果）。 */
    private final ModelContextService modelContextService;
    /** 工具调用 id 的收集口径与历史装配同源，不在这里另写一套解析。 */
    private final TurnViewAssembler turnViewAssembler;

    /**
     * @param sessionId 源会话
     * @param turnId    分叉点轮次（复制范围含它自己）
     * @throws ClientException 分叉点不在该会话里
     */
    public SessionBranchSource read(long sessionId, long turnId) {
        List<ChatTurn> turns = chatTurnService.findUpTo(sessionId, turnId);
        ChatTurn branchPoint = turns.stream()
                .filter(turn -> turn.getId() != null && turn.getId() == turnId)
                .findFirst()
                .orElseThrow(() -> new ClientException("分叉轮次不属于该会话"));
        Set<Long> turnIds = new LinkedHashSet<>();
        for (ChatTurn turn : turns) {
            turnIds.add(turn.getId());
        }
        List<SessionMessage> messages = messageRepository.findByTurnIds(sessionId, turnIds);
        List<ToolCall> toolCalls = loadToolCalls(messages);
        List<FileRecord> fileRecords = loadFileRecords(turns);
        List<Message> contextMessages = loadContextMessages(sessionId, turns, branchPoint);
        log.info("读取分叉历史: sessionId={}, turnId={}, turns={}, messages={}, toolCalls={}, fileRecords={}, contextMessages={}",
                sessionId, turnId, turns.size(), messages.size(), toolCalls.size(), fileRecords.size(),
                contextMessages.size());
        return new SessionBranchSource(branchPoint, turns, messages, toolCalls, fileRecords, contextMessages);
    }

    private List<ToolCall> loadToolCalls(List<SessionMessage> messages) {
        Set<String> ids = turnViewAssembler.collectToolCallIds(messages);
        return ids.isEmpty() ? List.of() : toolCallRepository.listByIds(ids);
    }

    /**
     * 文件编辑记录按归属键逐轮取一次：正常轮次取执行，分叉复制出的轮次取轮次派生的键。
     *
     * <p>二次分叉是这里最容易丢数据的地方：分叉会话里继承来的轮次没有执行，按执行取会一条都
     * 读不到，新副本的文件改动清单就整段空掉。</p>
     */
    private List<FileRecord> loadFileRecords(List<ChatTurn> turns) {
        List<FileRecord> records = new ArrayList<>();
        for (ChatTurn turn : turns) {
            records.addAll(fileRecordStore.listByExecution(BranchFileRecordScope.resolveExecutionKey(turn)));
        }
        return records;
    }

    /**
     * 分叉点的模型上下文。
     *
     * <p><b>分叉点是最后一轮时优先读会话当前上下文</b>：它天然包含 {@code /compact} 压缩后的结果
     * （压缩只重写 {@code session_context}，不回写旧执行检查点，读检查点会拿到压缩前的旧对话），
     * 也是二次分叉（最后一轮没有执行可查）唯一拿得到上下文的来源。</p>
     *
     * <p><b>从中段分叉时读分叉点那次执行的检查点</b>，不读会话当前上下文 —— 后者已经把分叉点之后
     * 的对话也包含进来，新会话一开局就带着本不该存在的历史。</p>
     *
     * <p>两条路都拿不到时返回空：宁可少给上下文，也不编造一份。</p>
     */
    private List<Message> loadContextMessages(long sessionId, List<ChatTurn> turns, ChatTurn branchPoint) {
        if (this.isLastTurn(turns, branchPoint)) {
            List<Message> current = modelContextService.find(sessionId).orElse(List.of());
            if (!current.isEmpty()) {
                return current;
            }
        }
        return this.loadCheckpointMessages(branchPoint);
    }

    /** 轮次列表按主键升序，最后一条就是分叉点的判据，不额外查一次库。 */
    private boolean isLastTurn(List<ChatTurn> turns, ChatTurn branchPoint) {
        return !turns.isEmpty() && branchPoint.getId().equals(turns.getLast().getId());
    }

    /**
     * 检查点里的上下文。
     *
     * <p>执行行还在但检查点文件已被回收时，存储层会抛 {@link IllegalStateException}：上下文没了是
     * 既有事实，不该让整个分叉失败 —— 历史消息仍然完整可见，按空上下文起跑即可。</p>
     */
    private List<Message> loadCheckpointMessages(ChatTurn branchPoint) {
        if (branchPoint.getExecutionId() == null) {
            return List.of();
        }
        try {
            return localExecutionRepository.findById(String.valueOf(branchPoint.getExecutionId()))
                    .map(Execution::getMessages)
                    .filter(messages -> messages != null && !messages.isEmpty())
                    .orElse(List.of());
        } catch (IllegalStateException reclaimed) {
            log.warn("分叉点检查点已不可读，模型上下文按空处理: turnId={}, executionId={}, error={}",
                    branchPoint.getId(), branchPoint.getExecutionId(), reclaimed.getMessage());
            return List.of();
        }
    }
}
