package com.summit.lx.session.application.service;

import com.summit.lx.checklist.domain.repository.ChecklistRepository;
import com.summit.lx.execution.application.service.ExecutionSessionCleanupService;
import com.summit.lx.session.application.event.SessionsPurgedEvent;
import com.summit.lx.session.application.port.SessionAttachmentStore;
import com.summit.lx.session.application.port.SessionDraftImageStore;
import com.summit.lx.session.application.port.SessionDraftStore;
import com.summit.lx.session.application.port.SessionImageCache;
import com.summit.lx.session.domain.repo.MessageRepository;
import com.summit.lx.session.domain.repo.SessionTokenAuditRepository;
import com.summit.lx.task.domain.repository.TaskRepository;
import com.summit.lx.toolcall.domain.repo.ToolCallRepository;
import com.summit.lx.turn.domain.repo.ChatTurnRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Collection;
import java.util.List;

/**
 * 删掉一批会话名下的全部附属数据（不含会话行本身）。
 *
 * <p><b>为什么独立成类</b>：会话删除入口负责的是「顺序」—— 先查树、再问执行、再删会话行；
 * 而「这批会话到底牵动哪些表、哪些文件」是另一回知识，塞进入口会变成一个什么都干的巨型方法。
 * 这里只做一件事，且只被会话删除调用。</p>
 *
 * <p><b>为什么每一步都必须删</b>：轮次、任务、清单都是执行行「是否还有业务引用」的判据；
 * 工具卡片、审计、上下文、图片则按会话归属直接持有数据。漏掉任何一类，都会留下永不被回收的孤儿。</p>
 *
 * <p><b>文件一律提交后删</b>：检查点目录、上下文正文、图片目录都由各自模块登记
 * {@code afterCommit}；本类只保证「库里的行先走」。</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class SessionDataPurger {

    private final MessageRepository messages;
    private final ChatTurnRepository turns;
    private final TaskRepository tasks;
    private final ChecklistRepository checklists;
    private final SessionTokenAuditRepository tokenAudits;
    private final ToolCallRepository toolCalls;
    private final ExecutionSessionCleanupService executions;
    private final ModelContextService contexts;
    private final SessionImageCache images;
    private final SessionDraftStore drafts;
    private final SessionDraftImageStore draftImages;
    private final SessionAttachmentStore sessionAttachments;
    @Autowired(required = false)
    private ApplicationEventPublisher eventPublisher;

    /**
     * 清理这批会话的附属数据。
     *
     * <p>调用方必须已经确认这些会话没有正在跑的执行：删掉运行中执行的检查点行，
     * 线程收尾时会重新插一条指向已删会话的孤儿。</p>
     *
     * @param sessionIds 整棵会话树的会话 id；空入参直接返回
     */    public void purge(Collection<Long> sessionIds) {
        if (sessionIds == null || sessionIds.isEmpty()) {
            return;
        }
        messages.batchDelBySessionIds(sessionIds.stream().toList());
        // 分叉轮次没有执行行，其文件编辑记录与基线目录只认轮次 id，必须在删轮次之前取出。
        List<Long> turnIds = turns.findIdsBySessionIds(sessionIds);
        turns.deleteBySessionIds(sessionIds);
        tasks.deleteBySessionIds(sessionIds);
        checklists.deleteBySessionIds(sessionIds);
        tokenAudits.deleteBySessionIds(sessionIds);
        // 卡片按 conversation_id 归属：不删就是无界累积的孤儿卡片。
        toolCalls.deleteByConversationIds(sessionIds);
        // 执行侧自己管检查点目录：删行在这里，删目录在提交后。
        executions.deleteBySessions(sessionIds, turnIds);
        // 上下文正文与引用行由它统一收口：库里删行、提交后删文件。
        contexts.deleteBySessionIds(sessionIds.stream().toList());
        // 图片以会话目录为单位：会话没了，目录里的哈希文件再无任何引用。
        images.deleteSessions(sessionIds);
        // 草稿是磁盘文件，没有库内引用可比对：同样等提交之后再删。
        deleteDraftFilesAfterCommit(sessionIds);
        log.debug("会话附属数据已清理: sessionCount={}", sessionIds.size());
    }

    /**
     * 提交后删草稿文件。
     *
     * <p>本方法在会话删除的短事务里被调用：事务没提交就删文件，一旦回滚，会话还在而草稿已经没了。</p>
     */
    private void deleteDraftFilesAfterCommit(Collection<Long> sessionIds) {
        List<Long> ids = List.copyOf(sessionIds);
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            // 没有活动事务（直接调用的用例）：行已经删了，同步删文件并发布清理事件即可。
            drafts.delete(ids);
            deleteDraftImages(ids);
            publishPurged(ids);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                drafts.delete(ids);
                deleteDraftImages(ids);
                publishPurged(ids);
            }
        });
    }

    private void publishPurged(List<Long> ids) {
        if (eventPublisher != null) {
            eventPublisher.publishEvent(new SessionsPurgedEvent(ids));
        }
    }

    /** 草稿图片与会话附件按会话整目录删：会话没了，它们就再没有读者。 */
    private void deleteDraftImages(List<Long> sessionIds) {
        for (Long sessionId : sessionIds) {
            draftImages.deleteSession(sessionId);
            sessionAttachments.deleteSession(sessionId);
        }
    }
}
