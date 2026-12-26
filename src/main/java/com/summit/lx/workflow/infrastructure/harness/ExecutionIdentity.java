package com.summit.lx.workflow.infrastructure.harness;

import com.summit.core.agent.AgentRequest;
import com.summit.core.agent.Execution;
import com.summit.core.tool.ToolExecution;
import com.summit.lx.execution.ExecutionAttributes;
import com.summit.lx.shared.model.ModelHeaderTemplates;

import java.util.Map;

/**
 * 从执行请求携带的不透明属性解析业务身份。
 *
 * <p><b>只解析属性，不查库</b>：执行快照里的 {@code attributes} 已带齐会话归属，
 * 手上已有执行对象时读属性即可。需要「由执行标识回查归属」的调用方走
 * {@code ExecutionLocator}（应用层，读领域仓储）—— 两者的区别是「手上有没有执行对象」，
 * 不是「谁能访问数据库」。</p>
 */
public final class ExecutionIdentity {

    private ExecutionIdentity() { }

    private static final String SESSION_ID = ExecutionAttributes.SESSION_ID;

    /** 执行携带的会话标识；属性缺失说明受理链路已坏，直接抛错而不是猜一个值。 */
    public static long sessionId(Execution execution) {
        return sessionId(execution.getAgentRequest());
    }

    public static long sessionId(AgentRequest request) {
        return sessionId(request.runtimeParametersOrDefault().getAttributes());
    }

    public static long sessionId(ToolExecution tool) {
        return sessionId(tool.getAttributes());
    }

    public static long sessionId(Map<String, Object> attributes) {
        Object value = attributes == null ? null : attributes.get(SESSION_ID);
        if (value == null) throw new IllegalArgumentException("执行请求缺少会话 ID");
        return Long.parseLong(value.toString());
    }

    /**
     * 请求头渲染用的会话上下文：渲染方（业务调用点）拿到的执行对象一键转成 {@code {{...}}} 占位符取值。
     *
     * <p>根执行没有根会话属性（它自己的会话就是根会话），这里与属性写入方保持同一个口径；
     * 属性缺失时对应占位符的请求头整体省略，不抛异常 —— 头只是随请求走的附加信息，
     * 不应该因为一个属性没拿到就把调用打死。</p>
     */
    public static ModelHeaderTemplates.HeaderContext headerContext(Execution execution) {
        return headerContext(execution.getAgentRequest().runtimeParametersOrDefault().getAttributes(),
                execution.getId());
    }

    /** 工具执行侧的同口径入口：工具调用携带的属性与执行标识与主执行是同一份。 */
    public static ModelHeaderTemplates.HeaderContext headerContext(ToolExecution execution) {
        return headerContext(execution.getAttributes(), execution.getExecutionId());
    }

    private static ModelHeaderTemplates.HeaderContext headerContext(Map<String, Object> attributes,
                                                                  String executionId) {
        Long sessionId = ExecutionAttributes.readLong(attributes, ExecutionAttributes.SESSION_ID);
        Long rootSessionId = ExecutionAttributes.readLong(attributes, ExecutionAttributes.ROOT_SESSION_ID);
        Long root = rootSessionId != null ? rootSessionId : sessionId;
        return ModelHeaderTemplates.HeaderContext.of(text(sessionId), text(root), executionId);
    }

    private static String text(Long id) {
        return id == null ? null : String.valueOf(id);
    }

    /**
     * 执行标识 → 数值主键；无法解析（框架在 executionId 缺省时回落 UUID）返回 {@code null}。
     *
     * <p>把「不是数字」当成「归属未知」，用于**观测落库**这类不得拖垮主链路的场景 ——
     * 拿不到归属就写 NULL，绝不抛异常。</p>
     */
    public static Long numericOrNull(String executionId) {
        if (executionId == null || executionId.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(executionId.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
