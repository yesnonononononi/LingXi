package com.summit.lx.workflow.application.input;

import cn.hutool.crypto.digest.DigestUtil;
import com.summit.lx.email.application.service.EmailService;
import com.summit.lx.email.application.vo.EmailMessageVO;
import com.summit.lx.email.domain.repository.EmailMessageReceiptRepository;
import com.summit.lx.execution.domain.repository.ExecutionRepository;
import com.summit.lx.session.domain.model.Session;
import com.summit.lx.session.domain.repo.SessionRepository;
import com.summit.lx.turn.domain.repo.ChatTurnRepository;
import com.summit.lx.workflow.application.chat.ChatCommand;
import com.summit.lx.workflow.application.chat.PreparedChatExecutor;
import com.summit.lx.workflow.application.chat.RequestPreparer;
import com.summit.lx.workflow.application.chat.RuntimeContext;
import com.summit.lx.workflow.application.pending.PendingTaskService;
import com.summit.lx.workflow.infrastructure.lifecycle.ExecutionCoordination;
import com.summit.lx.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * 外部 ACP 团队指挥者的异步邮件唤醒服务。
 *
 * <p>本地指挥者由 {@link InputTurnContinuation} 基于框架检查点文件唤醒；外部 ACP 指挥者不落本地检查点文件，
 * 因此在子成员完工或发信通知到达时，由本服务从业务 {@code execution} / {@code session} / {@code email_message}
 * 表直接判定空闲态、在单事务内受理新轮并写入邮件回执，随后交给 {@link PreparedChatExecutor#submitAsync} 续跑。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ExternalCommanderWakeupService {

    private final ExecutionRepository executions;
    private final SessionRepository sessions;
    private final ChatTurnRepository turns;
    private final SessionExecutionRegistry registry;
    private final PendingTaskService pendingChats;
    private final EmailService emailService;
    private final EmailMessageReceiptRepository receiptRepository;
    private final RequestPreparer preparer;
    private final PreparedChatExecutor executor;
    private final PlatformTransactionManager transactionManager;

    /**
     * 按协作根执行 ID 复查是否存在发给外部 ACP 指挥者的未投递邮件；若存在且根会话空闲则发起新一轮续跑。
     *
     * @param rootExecutionId 外部指挥者根执行 ID
     */
    public void wakeupByExecutionId(long rootExecutionId) {
        Long sessionId = executions.findById(rootExecutionId)
                .map(com.summit.lx.execution.domain.model.Execution::getSessionId)
                .orElse(null);
        if (sessionId == null) {
            return;
        }
        Session session = sessions.findById(sessionId).orElse(null);
        if (session == null || session.getTeamId() == null) {
            return;
        }

        RuntimeContext admitted;
        synchronized (ExecutionCoordination.monitor("session:" + sessionId)) {
            if (pendingChats.deferAutomatic(sessionId, rootExecutionId)
                    || registry.isRootRunning(sessionId)
                    || registry.isCancelled(sessionId)
                    || ExecutionCoordination.isResumingSession(sessionId)
                    || !executions.findUnfinishedBySessions(List.of(sessionId)).isEmpty()) {
                return;
            }
            List<EmailMessageVO> candidates = emailService.pendingItemsUndelivered(sessionId, sessionId);
            if (candidates == null || candidates.isEmpty()) {
                return;
            }
            List<EmailMessageVO> claimed = new ArrayList<>();
            for (EmailMessageVO item : candidates) {
                if (item != null && item.getId() != null
                        && emailService.claimDelivery(item.getId(), String.valueOf(rootExecutionId))) {
                    claimed.add(item);
                }
            }
            if (claimed.isEmpty()) {
                return;
            }
            List<Long> claimedIds = claimed.stream().map(EmailMessageVO::getId).toList();
            String commandId = "auto-input:" + sessionId + ":" + DigestUtil.sha256Hex(
                    claimedIds.stream().map(id -> "mail:" + id).toList().toString());
            if (turns.findByCommandId(commandId).isPresent()) {
                return;
            }

            StringBuilder text = new StringBuilder(PendingInputTexts.CONTINUATION_HEADER);
            for (EmailMessageVO item : claimed) {
                text.append("成员 @").append(item.getSenderId())
                        .append(" (subSessionId ").append(item.getSenderSessionId())
                        .append(") 发来消息：\n")
                        .append(item.getContent()).append("\n");
            }
            ChatCommand command = new ChatCommand(text.toString(), sessionId, null, null, null,
                    false, List.of(), List.of(), commandId);
            RuntimeContext context = preparer.prepare(command);
            if (!context.isExternal() || context.teamId() == null) {
                return;
            }

            synchronized (ExecutionCoordination.monitor("control:" + sessionId)) {
                if (pendingChats.deferAutomatic(sessionId, rootExecutionId)
                        || !registry.tryBeginAutomaticRoot(sessionId, context.executionContext().executionId())) {
                    return;
                }
            }
            try {
                if (registry.isCancelled(sessionId)) {
                    registry.finishRoot(sessionId, context.executionContext().executionId());
                    return;
                }
                admitted = admitWithReceipts(context, commandId, claimedIds, sessionId);
            } catch (RuntimeException failure) {
                registry.finishRoot(sessionId, context.executionContext().executionId());
                throw failure;
            }
            if (admitted == null) {
                registry.finishRoot(sessionId, context.executionContext().executionId());
                return;
            }
        }
        log.info("外部 ACP 指挥者收到队员邮件并自动续跑: sessionId={}, executionId={}",
                sessionId, admitted.executionContext().executionId());
        executor.submitAsync(admitted);
    }

    private RuntimeContext admitWithReceipts(RuntimeContext context, String commandId,
                                             List<Long> claimedIds, long sessionId) {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        return tx.execute(status -> {
            if (turns.findByCommandId(commandId).isPresent()) {
                return null;
            }
            RuntimeContext admitted = executor.admit(context, commandId);
            receiptRepository.markDelivered(
                    claimedIds, admitted.executionContext().executionId(), sessionId, Instant.now());
            return admitted;
        });
    }
}
