package com.summit.dp.workflow.infrastructure.tools.checklist;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.agent.AgentRequest;
import com.summit.core.agent.Execution;
import com.summit.core.agent.ToolSpec;
import com.summit.core.tool.ToolExecution;
import com.summit.dp.checklist.application.ChecklistVO;
import com.summit.dp.execution.ExecutionAttributes;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.tools.application.port.ToolCatalog;
import com.summit.dp.workflow.infrastructure.harness.ExecutionIdentity;
import com.summit.dp.workflow.infrastructure.tools.arguments.ToolArgumentReader;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 清单工具共用的参数解析与回执渲染。
 *
 * <p>放在工具包而不是应用层：这些是「给模型看的形状」，不是业务规则。
 * 业务规则一律在 {@code ChecklistService} 与领域对象里，Executor 只解析参数、委派、翻译错误。</p>
 */
final class ChecklistToolSupport {

    private ChecklistToolSupport() {
    }

    /** 解析模型下发的 JSON 参数；键名漂移与格式错误都收敛成可读中文，而不是栈。 */
    static <T> T parse(String args, Class<T> type) {
        return ToolArgumentReader.read(args, type);
    }

    /** 会话归属只从执行上下文取，模型不能指定；子会话拿到的是自己的会话。 */
    static long sessionId(ToolExecution toolExecution) {
        return ExecutionIdentity.sessionId(toolExecution);
    }

    /** 记录用的 Agent 标识，缺失即为 {@code null}，不阻断调用。 */
    static Long agentId(ToolExecution toolExecution) {
        return ExecutionAttributes.readLong(toolExecution.getAttributes(), ExecutionAttributes.AGENT_ID);
    }
    /**
     * 本次执行是否拿到了能修改清单的工具。
     *
     * <p>只认 {@code update_checklist_step}：它是唯一能把步骤推到终态的入口。
     * 工具集未知（{@code null}）按「没有能力」处理——无法证明能推进，就不该注入或提醒。</p>
     */
    static boolean canMaintain(Execution execution) {
        AgentRequest request = execution.getAgentRequest();
        if (request == null) {
            return false;
        }
        ToolSpec spec = request.toolSpecOrDefault();
        List<String> tools = spec.getToolList();
        List<String> forbidden = spec.getForbiddenTools();
        return tools != null && tools.contains(ToolCatalog.UPDATE_CHECKLIST_STEP)
                && (forbidden == null || !forbidden.contains(ToolCatalog.UPDATE_CHECKLIST_STEP));
    }

    /** 完整快照只在模型主动查询时返回，避免每次写入都复制全部步骤。 */
    static String renderSnapshot(ObjectMapper objectMapper, ChecklistVO snapshot) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("checklist", snapshot);
        payload.put("hint", hint(snapshot));
        return serialize(objectMapper, payload);
    }

    /** 写回执不含步骤正文，体积不随清单长度增长。 */
    static String renderReceipt(ObjectMapper objectMapper, ChecklistVO snapshot) {
        return renderReceipt(objectMapper, snapshot, null, false);
    }

    /** 继续下一步只携带一个后续步骤的权威标识和状态，重试时也不暗示它刚被启动。 */
    static String renderReceipt(ObjectMapper objectMapper, ChecklistVO snapshot, Long stepId, boolean includeNextStep) {
        List<ChecklistVO.StepVO> steps = snapshot.sortedSteps();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("checklistId", snapshot.getChecklistId());
        payload.put("status", snapshot.getStatus());
        payload.put("progressVersion", snapshot.getProgressVersion());
        payload.put("stepCount", steps.size());
        payload.put("openStepCount", steps.stream().filter(ChecklistToolSupport::isOpen).count());
        steps.stream().filter(step -> Objects.equals(step.getStepId(), stepId)).findFirst().ifPresent(step -> {
            payload.put("step", buildStepIdentity(step));
            if (includeNextStep) {
                steps.stream().filter(candidate -> candidate.getSeq() > step.getSeq())
                        .filter(ChecklistToolSupport::isOpen).findFirst()
                        .ifPresent(following -> payload.put("nextStep", buildStepIdentity(following)));
            }
        });
        payload.put("hint", "DELETED".equals(snapshot.getStatus()) ? hint(snapshot)
                : "Call get_current_checklist when you need stepIds or the full checklist.");
        return serialize(objectMapper, payload);
    }

    private static boolean isOpen(ChecklistVO.StepVO step) {
        return "PENDING".equals(step.getStatus()) || "IN_PROGRESS".equals(step.getStatus());
    }

    private static Map<String, Object> buildStepIdentity(ChecklistVO.StepVO step) {
        return Map.of("stepId", step.getStepId(), "seq", step.getSeq(), "status", step.getStatus());
    }

    private static String serialize(ObjectMapper objectMapper, Map<String, Object> payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException e) {
            throw new ClientException("Failed to serialize checklist tool receipt", e);
        }
    }

    private static String hint(ChecklistVO snapshot) {
        if (snapshot == null) {
            return "No checklist exists for the current session; use create_checklist to track a multi-step task.";
        }
        return switch (snapshot.getStatus()) {
            case "ACTIVE" -> "Mark a step IN_PROGRESS with update_checklist_step before starting it, and report its actual outcome immediately upon finishing.";
            case "COMPLETED" -> "Checklist completed successfully; pass checklistId to update steps or modify structure if corrections are needed.";
            case "FAILED" -> "Checklist closed with failed steps—do not treat as succeeded; pass checklistId to correct steps or modify structure.";
            case "CLOSED" -> "Checklist closed with skipped steps—do not treat as fully succeeded; pass checklistId to correct steps or modify structure.";
            case "UNFINISHED" -> "Checklist was closed due to lack of progress: pass checklistId to update steps; no other active checklist may exist in the session before re-activating.";
            case "DELETED" -> "Checklist deleted: history is preserved and can no longer be modified.";
            default -> "Unknown checklist status.";
        };
    }
}
