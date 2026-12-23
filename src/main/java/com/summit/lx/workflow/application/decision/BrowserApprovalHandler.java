package com.summit.lx.workflow.application.decision;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.agent.Execution;
import com.summit.core.tool.ToolDefinition;
import com.summit.core.tool.ToolExecution;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.toolcall.application.convert.ToolCallConverter;
import com.summit.lx.toolcall.domain.model.ToolCall;
import com.summit.lx.toolcall.domain.model.ToolCallKind;
import com.summit.lx.toolcall.domain.model.ToolCallKeys;
import com.summit.lx.toolcall.domain.model.ToolCallOutcome;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 浏览器敏感操作审批形态：批准后按快照重放那次内置浏览器 MCP 工具调用（一次授权只作用于这一次调用）。
 */
@Component
@RequiredArgsConstructor
public class BrowserApprovalHandler implements ApprovalKindHandler {

    /** 批准后、调用尚未跑完时写进槽位的占位输出；崩溃后据此看出「已受理、结果未知」。 */
    private static final String APPROVED_PENDING_OUTPUT = "浏览器操作已批准，正在执行";
    private static final String REJECTED_OUTPUT = "用户拒绝，浏览器操作未执行";
    private static final String CANCELLED_OUTPUT = "浏览器操作未执行：执行已取消";

    private final ObjectMapper objectMapper;
    private final ToolCallConverter converter;
    private final ApprovedBrowserToolResolver tools;

    @Override
    public ToolCallKind kind() {
        return ToolCallKind.BROWSER;
    }

    /**
     * 重建待执行的浏览器调用。
     *
     * <p>浏览器 MCP 工具不读工作空间与访问档位，因此这里不带降级或抬档：重放的参数与快照一致即等价于
     * 那次被挂起的调用。{@code sessionId} 由宿主 MCP 绑定器在执行时按本次执行的会话注入，
     * 服务侧据此认出这是 LingXi 会话放行的调用而不是外部客户端。</p>
     */
    @Override
    public ToolExecution restore(Execution execution, ToolCall card) {
        ToolDefinition<?> tool = tools.resolve(card.getToolName());
        return ToolExecution.builder()
                .id(card.getId())
                .executionId(execution.getId())
                .responseId(execution.getLastResponseId())
                .toolDefinition(tool)
                .args(readArgs(card))
                .attributes(execution.getAgentRequest().runtimeParametersOrDefault().getAttributes())
                .eventMetaData(execution.eventMetaData())
                .build();
    }

    @Override
    public String pendingOutput() {
        return APPROVED_PENDING_OUTPUT;
    }

    @Override
    public String rejectedOutput() {
        return REJECTED_OUTPUT;
    }

    @Override
    public String cancelledOutput() {
        return CANCELLED_OUTPUT;
    }

    @Override
    public String interruptedReason(String cause) {
        return "浏览器操作审批执行中断；该操作可能已产生副作用，请先在页面中核对实际结果：" + cause;
    }

    @Override
    public String rawOutput(ToolCallOutcome outcome, String output, String reason) {
        return converter.mutationOutcome(outcome, output, reason);
    }

    /** 从 {@code content}（{@code kind=BROWSER}）取回模型原始参数重放。 */
    private String readArgs(ToolCall card) {
        JsonNode node = null;
        if (card.getContent() != null && !card.getContent().isBlank()) {
            try {
                node = objectMapper.readTree(card.getContent());
            } catch (Exception malformed) {
                node = null;
            }
        }
        if (node == null || !node.hasNonNull(ToolCallKeys.ARGS)) {
            throw new ClientException("浏览器操作审批快照不存在");
        }
        return node.get(ToolCallKeys.ARGS).asText();
    }
}
