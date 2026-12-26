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
import com.summit.lx.user_configs.application.service.SettingsProvider;
import com.summit.lx.user_configs.application.vo.SettingsView;
import com.summit.lx.workflow.application.chat.ChatCommand;
import com.summit.lx.workflow.application.chat.PreparedChatExecutor;
import com.summit.lx.workflow.application.chat.RequestPreparer;
import com.summit.lx.workflow.application.chat.RuntimeContext;
import com.summit.lx.workflow.application.input.MailInputChannel.ClaimedMail;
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
    private final SettingsProvider settingsProvider;

    /** 本地续跑没有额外前置判据：阻断检查已覆盖全部本地门禁。 */
    private static final BooleanSupplier ALWAYS_ALLOWED = () -> true;
    /** 本地续跑不做上下文形态校验：框架执行天然带模型身份。 */
    private static final Predicate<RuntimeContext> ANY_CONTEXT = context -> true;
    /** 本地续跑没有受理成功后的附带动作。 */
    private static final Runnable NO_FOLLOW_UP = () -> {};

    public void continueTurn(Execution previous) {
        if (ExecutionAttributes.readLong(InputAutomationPolicy.attributes(previous), ExecutionAttributes.ROOT_EXECUTION_ID) != null) return;
        long sessionId = ExecutionIdentity.sessionId(previous);
        long previousExecutionId = Long.parseLong(previous.getId());
        TurnAdmitter admitter = (context, commandId, mail) -> {
            preparer.freezeRuntimeConfigurations(context);
            return admission.admit(context, previous, commandId, mail.items());
        };
        runContinuation(new ContinuationSpec(sessionId, previousExecutionId, ALWAYS_ALLOWED,
                () -> mailChannel.pollPendingMail(previous), ANY_CONTEXT, admitter, NO_FOLLOW_UP));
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
        // 显式守卫：仅允许协作根会话自动续跑（团队指挥者，或开启通用委派的外部单聊根会话），避免外部子执行误入。
        if (session == null || !Long.valueOf(sessionId).equals(session.ownerRootSessionId())) {
            return;
        }
        boolean isTeamSession = session.getTeamId() != null;
        if (!isTeamSession && !subAgentModeEnabled()) {
            return;
        }
        String claimExecutionId = String.valueOf(rootExecutionId);
        TurnAdmitter admitter = (context, commandId, mail) ->
                admission.admitExternal(context, mail, commandId, sessionId);
        BooleanSupplier roundsAvailable = () -> {
            if (!externalAutoRounds.isLimitReached(sessionId)) {
                return true;
            }
            log.info("外部 ACP 指挥者已达连续自动续跑上限（{} 轮），暂停自动唤醒: sessionId={}",
                    InputAutomationPolicy.MAX_AUTO_ROUNDS, sessionId);
            return false;
        };
        Predicate<RuntimeContext> contextGuard = isTeamSession
                ? RuntimeContext::isExternalTeamCommander
                : ctx -> ctx.isExternal() && ctx.teamId() == null;
        RuntimeContext admitted = runContinuation(new ContinuationSpec(sessionId, rootExecutionId, roundsAvailable,
                () -> mailChannel.pollPendingMail(sessionId, claimExecutionId),
                contextGuard,
                admitter,
                () -> externalAutoRounds.recordAutoRound(sessionId)));
        if (admitted != null) {
            log.info("外部 ACP 根会话收到子代理通知并自动续跑: sessionId={}, teamId={}, executionId={}",
                    sessionId, session.getTeamId(), admitted.executionContext().executionId());
        }
    }

    private boolean subAgentModeEnabled() {
        return settingsProvider != null && settingsProvider.current()
                .map(SettingsView::subAgentMode)
                .orElse(false);
    }

    /** 受理动作：本地走检查点属性、外部走同事务回执，骨架其余步骤完全一致。 */
    @FunctionalInterface
    private interface TurnAdmitter {
        RuntimeContext admit(RuntimeContext context, String commandId, ClaimedMail mail);
    }

    /**
     * 一次自动续跑受理的入参：阻断前判据、认领、上下文校验与受理动作各自具名，
     * 调用点不再靠位置猜回调含义。
     */
    private record ContinuationSpec(
            long sessionId,
            long previousExecutionId,
            BooleanSupplier preCheck,
            Supplier<ClaimedMail> mailPoller,
            Predicate<RuntimeContext> contextGuard,
            TurnAdmitter admitter,
            Runnable onAdmitted
    ) {
    }

    private RuntimeContext runContinuation(ContinuationSpec spec) {
        long sessionId = spec.sessionId();
        RuntimeContext admitted;
        synchronized (ExecutionCoordination.monitor("session:" + sessionId)) {
            if (isSessionBlocked(sessionId, spec.previousExecutionId())) return null;
            if (forwardToNewerExecution(sessionId, spec.previousExecutionId())) return null;
            if (!spec.preCheck().getAsBoolean()) return null;
            ClaimedMail mail = spec.mailPoller().get();
            if (mail == null || mail.isEmpty()) return null;
            String commandId = buildMailCommandId(sessionId, mail.items());
            if (turns.findByCommandId(commandId).isPresent()) return null;
            String text = formatMailContinuation(mail.items());
            ChatCommand command = new ChatCommand(text, sessionId, null, null, null,
                    false, List.of(), List.of(), commandId);
            RuntimeContext context = preparer.prepare(command);
            if (!spec.contextGuard().test(context)) return null;
            context.pendingUserMessage().markPendingCompaction();
            admitted = admitAutomaticTurn(sessionId, spec.previousExecutionId(), context,
                    () -> spec.admitter().admit(context, commandId, mail));
            if (admitted == null) return null;
            spec.onAdmitted().run();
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
