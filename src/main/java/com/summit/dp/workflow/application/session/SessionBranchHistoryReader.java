package com.summit.dp.workflow.application.session;

import com.summit.core.agent.Execution;
import com.summit.core.conversation.message.Message;
import com.summit.dp.session.application.convert.TurnViewAssembler;
import com.summit.dp.session.domain.model.SessionMessage;
import com.summit.dp.session.domain.repo.MessageRepository;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.toolcall.domain.model.ToolCall;
import com.summit.dp.toolcall.domain.repo.ToolCallRepository;
import com.summit.dp.turn.application.service.ChatTurnService;
import com.summit.dp.turn.domain.model.ChatTurn;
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
        List<Message> contextMessages = loadContextMessages(branchPoint);
        log.info("读取分叉历史: sessionId={}, turnId={}, turns={}, messages={}, toolCalls={}, fileRecords={}, contextMessages={}",
                sessionId, turnId, turns.size(), messages.size(), toolCalls.size(), fileRecords.size(),
                contextMessages.size());
        return new SessionBranchSource(branchPoint, turns, messages, toolCalls, fileRecords, contextMessages);
    }

    private List<ToolCall> loadToolCalls(List<SessionMessage> messages) {
        Set<String> ids = turnViewAssembler.collectToolCallIds(messages);
        return ids.isEmpty() ? List.of() : toolCallRepository.listByIds(ids);
    }

    /** 文件编辑记录按执行归属，逐执行取一次；执行已终结，不涉及并发写入。 */
    private List<FileRecord> loadFileRecords(List<ChatTurn> turns) {
        List<FileRecord> records = new ArrayList<>();
        for (ChatTurn turn : turns) {
            if (turn.getExecutionId() == null) {
                continue;
            }
            records.addAll(fileRecordStore.listByExecution(turn.getExecutionId()));
        }
        return records;
    }

    /**
     * 模型上下文取分叉点那次执行检查点里的消息，<b>不读父会话当前的 session_context</b>。
     *
     * <p>后者是「整个会话最新一轮」的上下文：从中段分叉时，它已经把分叉点之后的对话也包含进来，
     * 新会话一开局就带着本不该存在的历史。</p>
     *
     * <p>分叉点没有执行（受理即失败）或检查点已被回收时返回空：此时新会话从零上下文起跑，
     * 但历史消息仍然完整可见 —— 宁可少给上下文，也不编造一份。</p>
     */
    private List<Message> loadContextMessages(ChatTurn branchPoint) {
        if (branchPoint.getExecutionId() == null) {
            return List.of();
        }
        return localExecutionRepository.findById(String.valueOf(branchPoint.getExecutionId()))
                .map(Execution::getMessages)
                .filter(messages -> messages != null && !messages.isEmpty())
                .orElse(List.of());
    }
}
