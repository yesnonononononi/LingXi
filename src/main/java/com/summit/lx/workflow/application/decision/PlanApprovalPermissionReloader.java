package com.summit.lx.workflow.application.decision;

import com.summit.core.agent.AgentRequest;
import com.summit.core.agent.AgentRuntimeParameters;
import com.summit.core.agent.Execution;
import com.summit.core.agent.ToolSpec;
import com.summit.ddd.application.vo.Result;
import com.summit.lx.execution.ExecutionAttributes;
import com.summit.lx.session.application.service.SessionService;
import com.summit.lx.shared.model.AgentPermissionMode;
import com.summit.lx.shared.vo.SessionVO;
import com.summit.lx.toolcall.domain.model.ToolCallAction;
import com.summit.lx.toolcall.domain.model.ToolCallKind;
import com.summit.lx.tools.application.service.ToolListProcessor;
import com.summit.lx.workflow.application.chat.ExecutorPermissionResolver;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

/**
 * 计划批准后的临时只读压制解除器。
 *
 * <p>仅当 {@code /plan} 轮次的 PLAN 卡片被 {@code APPROVE} 时，在决策提交事务内、检查点落库前
 * 原地更新 {@code AgentRequest} 的三处状态：运行属性（写入真实档位并移除 {@link ExecutionAttributes#PLAN_MODE}）、
 * 工作区选项（真实档位对应的访问模式）与工具禁用名单（基于既有 {@code toolList + deferredTools} 重算，
 * 不改动声明清单以保前缀缓存）。拒绝或其他动作不做任何修改。</p>
 */
@Component
@RequiredArgsConstructor
public class PlanApprovalPermissionReloader {

    private final SessionService sessionService;
    private final ExecutorPermissionResolver executorPermissionResolver;
    private final ToolListProcessor toolListProcessor;

    /**
     * 只读预估 PLAN 卡片批准后的生效权限档位，不修改检查点。
     *
     * @param execution      当前挂起的执行
     * @param conversationId 会话 id（属性缺失 {@code SESSION_ID} 时回落使用）
     * @return 批准后生效的权限档位
     */
    public AgentPermissionMode resolveEffectiveModeAfterApproval(Execution execution, Long conversationId) {
        if (execution == null || execution.getAgentRequest() == null) {
            return AgentPermissionMode.DEFAULT;
        }
        Map<String, Object> attrs = execution.getAgentRequest().runtimeParametersOrDefault().getAttributes();
        if (!ExecutionAttributes.isPlanMode(attrs)) {
            return AgentPermissionMode.from(attrs);
        }
        return resolveTargetMode(attrs, conversationId);
    }

    /**
     * 在 PLAN 批准且执行处于 {@code /plan} 临时只读压制态时，解除压制并刷新检查点请求。
     *
     * @param execution      当前挂起的执行
     * @param kind           卡片形态
     * @param action         用户决策动作
     * @param conversationId 会话 id（属性缺失 {@code SESSION_ID} 时回落使用）
     */
    public void reloadIfNeeded(Execution execution, ToolCallKind kind, ToolCallAction action, Long conversationId) {
        if (execution == null || kind != ToolCallKind.PLAN || action != ToolCallAction.APPROVE) {
            return;
        }
        AgentRequest request = execution.getAgentRequest();
        if (request == null) {
            return;
        }
        AgentRuntimeParameters currentParams = request.runtimeParametersOrDefault();
        Map<String, Object> currentAttrs = currentParams.getAttributes();
        if (!ExecutionAttributes.isPlanMode(currentAttrs)) {
            return;
        }
        AgentPermissionMode targetMode = resolveTargetMode(currentAttrs, conversationId);

        Map<String, Object> updatedAttrs = currentAttrs == null ? new HashMap<>() : new HashMap<>(currentAttrs);
        updatedAttrs.put(AgentPermissionMode.ATTRIBUTE_KEY, targetMode.name());
        updatedAttrs.remove(ExecutionAttributes.PLAN_MODE);
        Map<String, Object> eventMetaData = currentParams.getEventMetaData() == null
                ? Map.of() : Map.copyOf(currentParams.getEventMetaData());
        request.setRuntimeParameters(AgentRuntimeParameters.builder()
                .attributes(Map.copyOf(updatedAttrs))
                .eventMetaData(eventMetaData)
                .build());
        request.setWorkspaceOptions(targetMode.workspaceOptions());
        ToolSpec currentSpec = request.toolSpecOrDefault();
        request.setToolSpec(toolListProcessor.recomputeForbiddenTools(
                currentSpec, targetMode, ExecutionAttributes.isUnattended(updatedAttrs)));
    }

    /** 解析执行体配置上的真实权限档位（与 {@code RequestPreparer#resolveBinding} 同源）。 */
    private AgentPermissionMode resolveTargetMode(Map<String, Object> attrs, Long conversationId) {
        Long sessionId = ExecutionAttributes.readLong(attrs, ExecutionAttributes.SESSION_ID);
        if (sessionId == null) {
            sessionId = conversationId;
        }
        SessionVO session = null;
        if (sessionId != null && sessionId > 0) {
            Result<SessionVO> result = sessionService.findById(sessionId);
            session = result == null ? null : result.getData();
        }
        return executorPermissionResolver.resolve(session, null).permissionMode();
    }
}
