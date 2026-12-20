package com.summit.dp.workflow.infrastructure.tools.sub_agent;

import com.summit.core.anno.Tool;
import com.summit.core.anno.type.*;
import com.summit.core.tool.ConcurrentPolicy;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.core.tool.ToolExecutor;
import com.summit.dp.execution.ExecutionAttributes;
import com.summit.dp.session.domain.model.Session;
import com.summit.dp.session.domain.repo.SessionRepository;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.tools.application.port.ToolCatalog;
import com.summit.dp.workflow.application.chat.SessionExecutionStopper;
import com.summit.dp.workflow.infrastructure.tools.arguments.TerminateSubAgentToolArgument;
import com.summit.dp.workflow.infrastructure.tools.arguments.ToolArgumentReader;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * 终止子代理：把某个队员在当前会话里的子执行停掉，<b>固定给指挥者</b>。
 *
 * <p>取消链路与用户点「停止」完全同一条（{@link SessionExecutionStopper#stopChild}）：先标登记
 * （含「已受理但尚未建行」的待启动窗口），再在锁外逐个落库取消，剩下的收尾、终态广播与主会话唤醒
 * 全由既有生命周期投影承接。本类只负责把「终止哪个队员」翻译成一个子会话标识。</p>
 *
 * <p>目标子会话由「根会话 + agentId」唯一确定（同一根会话下层委派复用同一个子会话），
 * 所以模型不必、也不能指定执行标识 —— 能指定就说明它可以终止别人的执行。</p>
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
        It goes through the same cancellation path as the user's Stop button, scoped to that one sub-session: the sub-agent is interrupted, its execution closes as cancelled, and you are woken up when it settles.
        Use it when a delegated task is clearly off track, redundant or no longer needed. It does not delete the sub-session, its recorded outcome or any file it already produced.
        """,
    parameters = @ObjectValue(
        properties = {
            @ToolProperty(key = "agentId", value = @Value(
                type = ValueType.INTEGER,
                description = "Local agent id from the commander's teammate list (mutually exclusive with peerKey).")),
            @ToolProperty(key = "peerKey", value = @Value(
                type = ValueType.STRING,
                description = "Enabled external ACP agent peerKey (mutually exclusive with agentId).")),
            @ToolProperty(key = "agentName", value = @Value(
                type = ValueType.STRING,
                description = "That teammate's name. Display only: it never affects which sub-session is terminated."))
        },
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
        if (isSubExecution(toolExecution)) {
            return ToolExecuteResult.err("只有指挥者可以终止子代理，子代理之间不能互相终止");
        }

        TerminateSubAgentToolArgument arg = parseArgument(toolExecution.getArgs());
        Long agentId = arg == null ? null : arg.getAgentId();
        String peerKey = arg == null || arg.getPeerKey() == null ? null : arg.getPeerKey().trim();
        boolean hasAgentId = agentId != null;
        boolean hasPeerKey = peerKey != null && !peerKey.isEmpty();
        if (hasAgentId && hasPeerKey) {
            return ToolExecuteResult.err("agentId 与 peerKey 不能同时指定，请二选一");
        }
        if (!hasAgentId && !hasPeerKey) {
            return ToolExecuteResult.err("终止子代理需要 agentId 或 peerKey 参数");
        }
        if (hasAgentId && Objects.equals(agentId, toolScope.resolveCallerAgentId(toolExecution))) {
            return ToolExecuteResult.err("不能终止自己：请直接结束当前轮次");
        }
        Long rootSessionId = toolScope.resolveRootSessionId(toolExecution);
        if (rootSessionId == null) {
            return ToolExecuteResult.err("未确定当前会话，无法终止子代理");
        }

        try {
            Optional<Session> subSession = hasPeerKey
                    ? sessionRepository.findByRootAndExternalPeerKey(rootSessionId, peerKey)
                    : sessionRepository.findByRootAndAgent(rootSessionId, agentId);
            String targetLabel = hasPeerKey ? "外部代理 " + peerKey : "队员 " + agentId;
            if (subSession.isEmpty()) {
                return ToolExecuteResult.err(targetLabel + " 在本会话内还没有子会话，没有可终止的执行");
            }
            int cancelled = executionStopper.stopChild(rootSessionId, subSession.get().getId());
            if (cancelled == 0) {
                return ToolExecuteResult.success(targetLabel + " 当前没有在执行的子执行（可能已结束或从未开跑），无需终止。");
            }
            return ToolExecuteResult.success(String.format(
                    "已向%s的子执行发出终止（%d 条执行，子会话 %d）。它按用户「停止」同一条取消链路收尾，"
                            + "终结后你会收到通知，请据此决定是否重新委派或自己补做。",
                    targetLabel, cancelled, subSession.get().getId()));
        } catch (ClientException e) {
            // 服务层查不到是抛 ClientException（不是返回 null），这里翻译成工具回执文案。
            return ToolExecuteResult.err(e.getMessage());
        }
    }

    /** 子执行才带 {@code ROOT_SESSION_ID}；带它即为队员，不是指挥者。 */
    private static boolean isSubExecution(ToolExecution toolExecution) {
        Map<String, Object> attributes = toolExecution == null ? null : toolExecution.getAttributes();
        return ExecutionAttributes.readLong(attributes, ExecutionAttributes.ROOT_SESSION_ID) != null;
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
