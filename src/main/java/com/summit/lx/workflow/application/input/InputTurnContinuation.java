package com.summit.lx.workflow.application.input;

import cn.hutool.crypto.digest.DigestUtil;
import com.summit.core.agent.Execution;
import com.summit.lx.email.application.service.EmailService;
import com.summit.lx.email.application.vo.EmailMessageVO;
import com.summit.lx.email.domain.repository.EmailMessageReceiptRepository;
import com.summit.lx.execution.ExecutionAttributes;
import com.summit.lx.execution.ExecutionStatusCodes;
import com.summit.lx.execution.domain.repository.ExecutionRepository;
import com.summit.lx.session.application.event.SessionsPurgedEvent;
import com.summit.lx.session.domain.model.Session;
import com.summit.lx.session.domain.repo.SessionRepository;
import com.summit.lx.turn.domain.repo.ChatTurnRepository;
import com.summit.lx.workflow.application.chat.ChatCommand;
import com.summit.lx.workflow.application.chat.PreparedChatExecutor;
import com.summit.lx.workflow.application.chat.RequestPreparer;
import com.summit.lx.workflow.application.chat.RuntimeContext;
import com.summit.lx.workflow.application.pending.PendingTaskService;
import com.summit.lx.workflow.infrastructure.harness.ExecutionIdentity;
import com.summit.lx.workflow.infrastructure.lifecycle.ExecutionCoordination;
import com.summit.lx.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 正常完成后的新输入经标准受理创建真实身份，不复活旧执行（本地与外部 ACP 指挥者共用这一套会话级续跑受理）。
 *
 * <p><b>文本只由通道拼</b>：本地与外部指挥者都统一走 {@link MailInputChannel#continuationText}，
 * 杜绝第二份「成员 @x 发来消息」话术。</p>
 *
 * <p><b>外部指挥者自动轮次计数生命周期</b>（{@link #externalAutoRounds}）：
 * <ul>
 *   <li>谁置位/递增：{@link #continueExternalTurn} 成功受理一轮自动续跑时按 {@code sessionId} 递增 1；</li>
 *   <li>谁清除：用户发起新一轮人工对话时由 {@code ExternalRootExecutor} 调用 {@link #resetExternalAutoRounds} 清零，
 *       会话被清理时随 {@link SessionsPurgedEvent} 清除；</li>
 *   <li>清不掉会怎样：最多达到 {@link InputAutomationPolicy#MAX_AUTO_ROUNDS}（3 轮）后停止自动续跑，
 *       用户发送下一条消息立即清零恢复，既防无限空转也不会永久锁死。</li>
 * </ul></p>
 */
@Slf4j
@Component
public class InputTurnContinuation {
    private final ExecutionRepository executions;
    private final ChatTurnRepository turns;
    private final SessionExecutionRegistry registry;
    private final MailInputChannel mailChannel;
    private final InputTurnAdmission admission;
    private final RequestPreparer preparer;
    private final PreparedChatExecutor executor;
    private final ObjectProvider<InputWakeupService> wakeups;
    private final PendingTaskService pendingChats;
    private final SessionRepository sessions;
    private final EmailService emailService;
    private final EmailMessageReceiptRepository receiptRepository;
    private final PlatformTransactionManager transactionManager;
    /** 外部 ACP 指挥者的连续自动续跑轮次计数（本地执行存在检查点属性 AUTO_ROUNDS 中）。 */
    private final Map<Long, AtomicInteger> externalAutoRounds = new ConcurrentHashMap<>();

    @Autowired
    public InputTurnContinuation(ExecutionRepository executions,
                                 ChatTurnRepository turns,
                                 SessionExecutionRegistry registry,
                                 MailInputChannel mailChannel,
                                 InputTurnAdmission admission,
                                 RequestPreparer preparer,
                                 PreparedChatExecutor executor,
                                 ObjectProvider<InputWakeupService> wakeups,
                                 PendingTaskService pendingChats,
                                 SessionRepository sessions,
                                 EmailService emailService,
                                 EmailMessageReceiptRepository receiptRepository,
                                 PlatformTransactionManager transactionManager) {
        this.executions = executions;
        this.turns = turns;
        this.registry = registry;
        this.mailChannel = mailChannel;
        this.admission = admission;
        this.preparer = preparer;
        this.executor = executor;
        this.wakeups = wakeups;
        this.pendingChats = pendingChats;
        this.sessions = sessions;
        this.emailService = emailService;
        this.receiptRepository = receiptRepository;
        this.transactionManager = transactionManager;
    }

    /** 轻量单测构造重载（仅测本地续跑路径）。 */
    public InputTurnContinuation(ExecutionRepository executions,
                                 ChatTurnRepository turns,
                                 SessionExecutionRegistry registry,
                                 MailInputChannel mailChannel,
                                 InputTurnAdmission admission,
                                 RequestPreparer preparer,
                                 PreparedChatExecutor executor,
                                 ObjectProvider<InputWakeupService> wakeups,
                                 PendingTaskService pendingChats) {
        this(executions, turns, registry, mailChannel, admission, preparer, executor, wakeups, pendingChats,
                null, null, null, null);
    }

    /** 人工发起新一轮外部对话时清零自动续跑计数。 */
    public void resetExternalAutoRounds(long sessionId) {
        externalAutoRounds.remove(sessionId);
    }

    /** 会话被清理时一并回收计数，避免常驻内存泄漏。 */
    @EventListener
    public void onSessionsPurged(SessionsPurgedEvent event) {
        if (event == null) {
            return;
        }
        for (Long sessionId : event.sessionIds()) {
            if (sessionId != null) {
                externalAutoRounds.remove(sessionId);
            }
        }
    }

    public void continueTurn(Execution previous) {
        if (ExecutionAttributes.readLong(InputAutomationPolicy.attributes(previous), ExecutionAttributes.ROOT_EXECUTION_ID) != null) return;
        long sessionId = ExecutionIdentity.sessionId(previous);
        long previousExecutionId = Long.parseLong(previous.getId());
        RuntimeContext admitted;
        synchronized (ExecutionCoordination.monitor("session:" + sessionId)) {
            if (isSessionBlocked(sessionId, previousExecutionId)) return;
            if (forwardToNewerExecution(sessionId, previousExecutionId)) return;
            List<EmailMessageVO> mail = mailChannel.pollPendingItems(previous);
            if (mail.isEmpty()) return;
            String commandId = buildMailCommandId(sessionId, mail);
            if (turns.findByCommandId(commandId).isPresent()) return;
            String text = formatMailContinuation(mail);
            ChatCommand command = new ChatCommand(text, sessionId, null, null, null,
                    false, List.of(), List.of(), commandId);
            RuntimeContext context = preparer.prepare(command);
            context.pendingUserMessage().markPendingCompaction();
            admitted = admitAutomaticTurn(sessionId, previousExecutionId, context,
                    () -> {
                        preparer.freezeRuntimeConfigurations(context);
                        return admission.admit(context, previous, commandId, mail);
                    });
            if (admitted == null) return;
        }
        executor.submitAsync(admitted);
    }

    /**
     * 外部 ACP 团队指挥者的邮件续跑入口：与 {@link #continueTurn} 共享同一套锁序、幂等键、文案拼装与
     * 自动轮次上限（{@link InputAutomationPolicy#MAX_AUTO_ROUNDS}）。
     *
     * <p>必须在退出 {@code execution:<id>} 锁之后调用，避免与 {@code session: → execution:} 锁序反转。</p>
     */
    public void continueExternalTurn(long rootExecutionId) {
        if (sessions == null || emailService == null || receiptRepository == null || transactionManager == null) {
            return;
        }
        com.summit.lx.execution.domain.model.Execution prevRow = executions.findById(rootExecutionId).orElse(null);
        if (prevRow == null || prevRow.getSessionId() == null) {
            return;
        }
        // 与 InputAutomationPolicy#blockedReason 同口径：失败或已取消的根执行禁止自动续跑。
        Integer prevStatus = prevRow.getStatus();
        if (prevStatus == null || prevStatus != ExecutionStatusCodes.COMPLETED) {
            return;
        }
        long sessionId = prevRow.getSessionId();
        Session session = sessions.findById(sessionId).orElse(null);
        if (session == null || session.getTeamId() == null) {
            return;
        }

        RuntimeContext admitted;
        synchronized (ExecutionCoordination.monitor("session:" + sessionId)) {
            if (isSessionBlocked(sessionId, rootExecutionId)) return;
            if (forwardToNewerExecution(sessionId, rootExecutionId)) return;
            int usedRounds = externalAutoRounds.getOrDefault(sessionId, new AtomicInteger(0)).get();
            if (usedRounds >= InputAutomationPolicy.MAX_AUTO_ROUNDS) {
                log.info("外部 ACP 指挥者已达连续自动续跑上限（{} 轮），暂停自动唤醒: sessionId={}",
                        InputAutomationPolicy.MAX_AUTO_ROUNDS, sessionId);
                return;
            }
            List<EmailMessageVO> candidates = emailService.pendingItemsUndelivered(sessionId, sessionId);
            if (candidates == null || candidates.isEmpty()) return;
            List<EmailMessageVO> claimed = new ArrayList<>();
            for (EmailMessageVO item : candidates) {
                if (item != null && item.getId() != null
                        && emailService.claimDelivery(item.getId(), String.valueOf(rootExecutionId))) {
                    claimed.add(item);
                }
            }
            if (claimed.isEmpty()) return;

            String commandId = buildMailCommandId(sessionId, claimed);
            if (turns.findByCommandId(commandId).isPresent()) return;
            String text = formatMailContinuation(claimed);
            ChatCommand command = new ChatCommand(text, sessionId, null, null, null,
                    false, List.of(), List.of(), commandId);
            RuntimeContext context = preparer.prepare(command);
            if (!context.isExternal() || context.teamId() == null) {
                return;
            }
            context.pendingUserMessage().markPendingCompaction();
            List<Long> claimedIds = claimed.stream().map(EmailMessageVO::getId).toList();
            admitted = admitAutomaticTurn(sessionId, rootExecutionId, context,
                    () -> admitExternalWithReceipts(context, commandId, claimedIds, sessionId));
            if (admitted == null) return;
            externalAutoRounds.computeIfAbsent(sessionId, k -> new AtomicInteger(0)).incrementAndGet();
        }
        log.info("外部 ACP 指挥者收到队员邮件并自动续跑: sessionId={}, executionId={}",
                sessionId, admitted.executionContext().executionId());
        executor.submitAsync(admitted);
    }

    private boolean isSessionBlocked(long sessionId, long previousExecutionId) {
        return pendingChats.deferAutomatic(sessionId, previousExecutionId)
                || registry.isRootRunning(sessionId)
                || registry.isCancelled(sessionId)
                || ExecutionCoordination.isResumingSession(sessionId)
                || !executions.findUnfinishedBySessions(List.of(sessionId)).isEmpty();
    }

    private boolean forwardToNewerExecution(long sessionId, long previousExecutionId) {
        Long latest = executions.findLatestBySessionAndStatus(List.of(sessionId)).stream()
                .map(summary -> summary.getId()).max(Long::compareTo).orElse(null);
        if (latest != null && latest > previousExecutionId) {
            wakeups.getObject().resumeIfInputPending(latest);
            return true;
        }
        return false;
    }

    private RuntimeContext admitAutomaticTurn(long sessionId, long previousExecutionId, RuntimeContext context,
                                              java.util.function.Supplier<RuntimeContext> admitAction) {
        synchronized (ExecutionCoordination.monitor("control:" + sessionId)) {
            if (pendingChats.deferAutomatic(sessionId, previousExecutionId)
                    || !registry.tryBeginAutomaticRoot(sessionId, context.executionContext().executionId())) {
                return null;
            }
        }
        try {
            if (registry.isCancelled(sessionId)) {
                registry.finishRoot(sessionId, context.executionContext().executionId());
                return null;
            }
            RuntimeContext admitted = admitAction.get();
            if (admitted == null) {
                registry.finishRoot(sessionId, context.executionContext().executionId());
            }
            return admitted;
        } catch (RuntimeException failure) {
            registry.finishRoot(sessionId, context.executionContext().executionId());
            throw failure;
        }
    }

    private RuntimeContext admitExternalWithReceipts(RuntimeContext context, String commandId,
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

    private static String buildMailCommandId(long sessionId, List<EmailMessageVO> mail) {
        return "auto-input:" + sessionId + ":" + DigestUtil.sha256Hex(
                mail.stream().map(item -> "mail:" + item.getId()).toList().toString());
    }

    private static String formatMailContinuation(List<EmailMessageVO> mail) {
        StringBuilder text = new StringBuilder(PendingInputTexts.CONTINUATION_HEADER);
        for (EmailMessageVO item : mail) {
            text.append(MailInputChannel.continuationText(item));
        }
        return text.toString();
    }
}
