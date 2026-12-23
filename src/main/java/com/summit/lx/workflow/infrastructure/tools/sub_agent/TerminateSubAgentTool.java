package com.summit.lx.workflow.infrastructure.tools.sub_agent;

import com.summit.core.anno.Tool;
import com.summit.core.anno.type.*;
import com.summit.core.tool.ConcurrentPolicy;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.core.tool.ToolExecutor;
import com.summit.lx.session.domain.model.Session;
import com.summit.lx.session.domain.repo.SessionRepository;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.tools.application.port.ToolCatalog;
import com.summit.lx.workflow.application.chat.SessionExecutionStopper;
import com.summit.lx.workflow.infrastructure.tools.arguments.TerminateSubAgentToolArgument;
import com.summit.lx.workflow.infrastructure.tools.arguments.ToolArgumentReader;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 终止子代理：把某个子会话在当前协作会话里的子执行停掉，<b>固定给指挥者</b>。
 *
 * <p>取消链路与用户点「停止」完全同一条（{@link SessionExecutionStopper#stopChild}）：先标登记
 * （含「已受理但尚未建行」的待启动窗口），再在锁外逐个落库取消，剩下的收尾、终态广播与主会话唤醒
 * 全由既有生命周期投影承接。本类只负责把「终止哪一路子会话」翻译成一个子会话标识。</p>
 *
 * <p>目标只按 {@code subSessionId} 定位：同根同 Agent 可以有多路并行子会话，按 Agent 定位要么撞车、
 * 要么只能停最新一路，另一路就成了拔不掉的钉子。模型不必、也不能指定执行标识 —— 能指定就说明
 * 它可以终止别人的执行。</p>
 */
@Slf4j
@RequiredArgsConstructor
@Component
@Tool(
    id = ToolCatalog.TERMINATE_SUB_AGENT,
    name = ToolCatalog.TERMINATE_SUB_AGENT,
    executor = TerminateSubAgentTool.class,
    description = """
        Stop one teammate's running sub-agent execution in this collaboration session. Commander only: sub-agents cannot stop each other.
        The target is one sub-session, addressed by the subSessionId from its call_sub_agent receipt (or from a mail it sent you); the same agent may run several sub-sessions, and only the addressed one is stopped.
        It goes through the same cancellation path as the user's Stop button, scoped to that one sub-session: the sub-agent is interrupted, its execution closes as cancelled, and you are woken up when it settles.
        Use it when a delegated task is clearly off track, redundant or no longer needed. It does not delete the sub-session, its recorded outcome or any file it already produced.
        """,
    parameters = @ObjectValue(
        properties = {
            @ToolProperty(key = "subSessionId", value = @Value(
                type = ValueType.INTEGER,
                description = "Sub-session id of the target, from its call_sub_agent receipt or from a mail it sent you."))
        },
        required = {"subSessionId"},
        additionalProperties = OptionalBoolean.FALSE),
    concurrentPolicy = ConcurrentPolicy.CONCURRENT,
    hasSideEffects = true,
    maxOutput = 2_000,
    timeout = 10_000L)
public class TerminateSubAgentTool implements ToolExecutor {

    private final SessionRepository sessionRepository;
    /** 取消链路唯一实现：与用户「停止」共用，不另写一份取消逻辑。 */
    private final SessionExecutionStopper executionStopper;
    /** 身份解析唯一实现：与委派、窥探共用同一份根会话口径。 */
    private final SubAgentToolScope toolScope;

    @Override
    public @NonNull ToolExecuteResult execute(ToolExecution toolExecution) {
        // 固定给指挥者：子执行同样带 TEAM_ID，光靠工具名单拦截挡不住配置绕过，执行层再挡一次。
        if (toolScope.isSubExecution(toolExecution)) {
            return ToolExecuteResult.err("Only the commander can terminate sub-agents; sub-agents cannot terminate each other");
        }

        TerminateSubAgentToolArgument arg = parseArgument(toolExecution.getArgs());
        Long subSessionId = arg == null ? null : arg.getSubSessionId();
        if (subSessionId == null) {
            return ToolExecuteResult.err("subSessionId is required to terminate a sub-agent");
        }
        Long rootSessionId = toolScope.resolveRootSessionId(toolExecution);
        if (rootSessionId == null) {
            return ToolExecuteResult.err("Cannot determine current session to terminate sub-agent");
        }
        if (rootSessionId.equals(subSessionId)) {
            return ToolExecuteResult.err("Cannot terminate the commander itself; end the current turn instead");
        }

        try {
            Session subSession = sessionRepository.findById(subSessionId).orElse(null);
            if (subSession == null) {
                return ToolExecuteResult.err("Sub-session " + subSessionId + " does not exist");
            }
            if (!rootSessionId.equals(subSession.ownerRootSessionId())) {
                return ToolExecuteResult.err("Sub-session " + subSessionId + " does not belong to the current collaboration session and cannot be terminated");
            }
            String targetLabel = "sub-session " + subSession.getName() + " (" + subSessionId + ")";
            int cancelled = executionStopper.stopChild(rootSessionId, subSessionId);
            if (cancelled == 0) {
                return ToolExecuteResult.success(targetLabel + " has no currently running sub-execution (it may have already finished or never started); no termination needed.");
            }
            return ToolExecuteResult.success(String.format(
                    "Sent termination signal to %s (%d execution(s)). It follows the same cancellation path as the user's Stop button; "
                            + "you will be notified once it settles so you can decide whether to re-delegate or finish the work yourself.",
                    targetLabel, cancelled));
        } catch (ClientException e) {
            // 服务层查不到是抛 ClientException（不是返回 null），这里翻译成工具回执文案。
            return ToolExecuteResult.err(e.getMessage());
        }
    }

    /** 参数是模型下发的原始 JSON，不是裸数字。 */
    private TerminateSubAgentToolArgument parseArgument(String args) {
        if (args == null || args.isBlank()) {
            return null;
        }
        try {
            return ToolArgumentReader.read(args, TerminateSubAgentToolArgument.class);
        } catch (Exception e) {
            return null;
        }
    }
}
