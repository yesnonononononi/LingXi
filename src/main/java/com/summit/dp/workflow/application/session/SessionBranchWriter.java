package com.summit.dp.workflow.application.session;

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

import java.util.Map;

/**
 * 分叉副本落库：会话、轮次、消息、工具卡片、文件编辑记录，一个短事务写完。
 *
 * <p><b>为什么必须在一个事务里</b>：新会话一旦可见，历史就必须是完整的 —— 只有会话行落库、
 * 消息没进来，用户看到的就是一个空壳分叉。写入都是插入、没有跨事务依赖，事务长度只与本段历史
 * 的条数有关。</p>
 *
 * <p><b>事务内不做磁盘 IO</b>：模型上下文正文与文件编辑基线均由调用方在事务外预写好
 * （{@code ModelContextService#stage}、{@code FileRecordStore#stageBaseline}），
 * 这里只换库内引用与绑定路径。写文件 + 原子改名夹在两次插入之间，会把写锁持有时间放大到磁盘 IO 级别。</p>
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
     * @param copies            已重建主键的副本
     * @param stagedContextBody 事务外预写好的上下文正文标识；{@code null} 表示新会话从零上下文起跑
     * @param stagedBaselines   事务外预写好的文件基线路径映射（键为 {@code fileRecord.id}）
     */
    @Transactional
    public void write(SessionBranchCopies copies, String stagedContextBody, Map<String, String> stagedBaselines) {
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
            String baselinePath = stagedBaselines == null || record.id() == null
                    ? null : stagedBaselines.get(String.valueOf(record.id()));
            fileRecordStore.putStaged(record, baselinePath);
        }
        if (stagedContextBody != null) {
            modelContextService.attachStaged(branchSessionId, stagedContextBody);
        }
        log.info("分叉副本落库: branchSessionId={}, turns={}, messages={}, toolCalls={}, fileRecords={}, contextBound={}",
                branchSessionId, copies.turns().size(), copies.messages().size(),
                copies.toolCalls().size(), copies.fileRecords().size(), stagedContextBody != null);
    }
}
