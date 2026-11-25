package com.summit.dp.workflow.application.session;

import com.summit.core.conversation.message.Message;
import com.summit.dp.session.application.service.ModelContextService;
import com.summit.dp.session.domain.repo.MessageRepository;
import com.summit.dp.session.domain.repo.SessionRepository;
import com.summit.dp.toolcall.domain.model.ToolCall;
import com.summit.dp.toolcall.domain.repo.ToolCallRepository;
import com.summit.dp.turn.domain.model.ChatTurn;
import com.summit.dp.turn.domain.repo.ChatTurnRepository;
import com.summit.dp.workflow.infrastructure.tools.file.record.FileRecord;
import com.summit.dp.workflow.infrastructure.tools.file.record.FileRecordStore;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 分叉副本落库：会话、轮次、消息、工具卡片、文件编辑记录、模型上下文，一个短事务写完。
 *
 * <p><b>为什么必须在一个事务里</b>：新会话一旦可见，历史就必须是完整的 —— 只有会话行落库、
 * 消息没进来，用户看到的就是一个空壳分叉。写入都是插入、没有跨事务依赖，事务长度只与本段历史
 * 的条数有关。</p>
 *
 * <p><b>文件正文的清理跟着事务走</b>：模型上下文与文件编辑基线都由各自的存储在事务回滚时回收，
 * 这里不额外补偿；库是权威，残留文件只是垃圾。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SessionBranchWriter {

    private final SessionRepository sessionRepository;
    private final ChatTurnRepository chatTurnRepository;
    private final MessageRepository messageRepository;
    private final ToolCallRepository toolCallRepository;
    private final FileRecordStore fileRecordStore;
    private final ModelContextService modelContextService;

    /**
     * @param copies          已重建主键的副本
     * @param contextMessages 分叉点检查点里的模型上下文；空表示从零上下文起跑
     */
    @Transactional
    public void write(SessionBranchCopies copies, List<Message> contextMessages) {
        Long branchSessionId = copies.session().getId();
        sessionRepository.saveAndReturnId(copies.session());

        for (ChatTurn turn : copies.turns()) {
            chatTurnRepository.save(turn, branchSessionId);
        }
        messageRepository.appendAll(branchSessionId, branchSessionId, copies.messages());
        for (ToolCall toolCall : copies.toolCalls()) {
            toolCallRepository.save(toolCall);
        }
        for (FileRecord record : copies.fileRecords()) {
            fileRecordStore.put(record);
        }
        if (!contextMessages.isEmpty()) {
            modelContextService.replace(branchSessionId, contextMessages);
        }
        log.info("分叉副本落库: branchSessionId={}, turns={}, messages={}, toolCalls={}, fileRecords={}",
                branchSessionId, copies.turns().size(), copies.messages().size(),
                copies.toolCalls().size(), copies.fileRecords().size());
    }
}
