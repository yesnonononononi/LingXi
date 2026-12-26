package com.summit.lx.workflow.application.input;

import cn.hutool.crypto.digest.DigestUtil;
import com.summit.core.agent.Execution;
import com.summit.lx.email.application.vo.EmailMessageVO;
import com.summit.lx.execution.ExecutionAttributes;
import com.summit.lx.execution.ExecutionStatusCodes;
import com.summit.lx.execution.domain.repository.ExecutionRepository;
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
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * 正常完成后的新输入经标准受理创建真实身份，不复活旧执行（本地与外部 ACP 指挥者共用同一套参数化续跑骨架）。
 *
 * <p><b>文本只由通道拼</b>：本地与外部指挥者都统一走 {@link MailInputChannel#continuationText}，
 * 杜绝第二份「成员 @x 发来消息」话术。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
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
    private final ExternalAutoRoundPolicy externalAutoRounds;

    public void continueTurn(Execution previous) {
        if (ExecutionAttributes.readLong(InputAutomationPolicy.attributes(previous), ExecutionAttributes.ROOT_EXECUTION_ID) != null) return;
        long sessionId = ExecutionIdentity.sessionId(previous);
        long previousExecutionId = Long.parseLong(previous.getId());
        runContinuation(
                sessionId,
                previousExecutionId,
                () -> true,
                () -> mailChannel.pollPendingItems(previous),
                context -> true,
                (context, commandId, mail) -> {
                    preparer.freezeRuntimeConfigurations(context);
                    return admission.admit(context, previous, commandId, mail);
                },
                () -> {});
    }

    /**
     * 外部 ACP 团队指挥者的邮件续跑入口：与 {@link #continueTurn} 共享同一套锁序、幂等键、文案拼装与
     * 自动轮次上限（{@link ExternalAutoRoundPolicy}）。
     *
     * <p>必须在退出 {@code execution:<id>} 锁之后调用，避免与 {@code session: → execution:} 锁序反转。</p>
     */
    public void continueExternalTurn(long rootExecutionId) {
        com.summit.lx.execution.domain.model.Execution prevSummary = executions.findCheckpointSummary(rootExecutionId).orElse(null);
        if (prevSummary == null || prevSummary.getSessionId() == null) {
            return;
        }
        // 与 InputAutomationPolicy#blockedReason 同口径：失败或已取消的根执行禁止自动续跑。
        Integer prevStatus = prevSummary.getStatus();
        if (prevStatus == null || prevStatus != ExecutionStatusCodes.COMPLETED) {
            return;
        }
        long sessionId = prevSummary.getSessionId();
        Session session = sessions.findById(sessionId).orElse(null);
        // 显式守卫：仅允许团队根会话自动续跑，避免外部子执行误入。
        if (session == null || session.getTeamId() == null
                || !Long.valueOf(sessionId).equals(session.ownerRootSessionId())) {
            return;
        }
        String claimExecutionId = String.valueOf(rootExecutionId);
        RuntimeContext admitted = runContinuation(
                sessionId,
                rootExecutionId,
                () -> {
                    if (externalAutoRounds.isLimitReached(sessionId)) {
                        log.info("外部 ACP 指挥者已达连续自动续跑上限（{} 轮），暂停自动唤醒: sessionId={}",
                                InputAutomationPolicy.MAX_AUTO_ROUNDS, sessionId);
                        return false;
                    }
                    return true;
                },
                () -> mailChannel.pollPendingItems(sessionId, claimExecutionId),
                context -> context.isExternal() && context.teamId() != null,
                (context, commandId, mail) -> admission.admitExternal(context, claimExecutionId, commandId, mail, sessionId),
                () -> externalAutoRounds.recordAutoRound(sessionId));
        if (admitted != null) {
            log.info("外部 ACP 指挥者收到队员邮件并自动续跑: sessionId={}, executionId={}",
                    sessionId, admitted.executionContext().executionId());
        }
    }

    @FunctionalInterface
    private interface TurnAdmitter {
        RuntimeContext admit(RuntimeContext context, String commandId, List<EmailMessageVO> mail);
    }

    private RuntimeContext runContinuation(long sessionId,
                                           long previousExecutionId,
                                           BooleanSupplier preCheck,
                                           Supplier<List<EmailMessageVO>> mailPoller,
                                           Predicate<RuntimeContext> contextGuard,
                                           TurnAdmitter admitter,
                                           Runnable onAdmitted) {
        RuntimeContext admitted;
        synchronized (ExecutionCoordination.monitor("session:" + sessionId)) {
            if (isSessionBlocked(sessionId, previousExecutionId)) return null;
            if (forwardToNewerExecution(sessionId, previousExecutionId)) return null;
            if (!preCheck.getAsBoolean()) return null;
            List<EmailMessageVO> mail = mailPoller.get();
            if (mail == null || mail.isEmpty()) return null;
            String commandId = buildMailCommandId(sessionId, mail);
            if (turns.findByCommandId(commandId).isPresent()) return null;
            String text = formatMailContinuation(mail);
            ChatCommand command = new ChatCommand(text, sessionId, null, null, null,
                    false, List.of(), List.of(), commandId);
            RuntimeContext context = preparer.prepare(command);
            if (!contextGuard.test(context)) return null;
            context.pendingUserMessage().markPendingCompaction();
            admitted = admitAutomaticTurn(sessionId, previousExecutionId, context,
                    () -> admitter.admit(context, commandId, mail));
            if (admitted == null) return null;
            onAdmitted.run();
        }
        executor.submitAsync(admitted);
        return admitted;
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
                                              Supplier<RuntimeContext> admitAction) {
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
