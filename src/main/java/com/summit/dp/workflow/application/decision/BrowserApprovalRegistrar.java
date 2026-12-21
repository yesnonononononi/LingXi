package com.summit.dp.workflow.application.decision;

import com.summit.core.tool.ToolExecution;
import com.summit.dp.toolcall.application.command.ToolCallRegisterCommand;
import com.summit.dp.toolcall.application.convert.ToolCallConverter;
import com.summit.dp.toolcall.application.service.ToolCallRegistrar;
import com.summit.dp.toolcall.domain.model.ToolCallKind;
import com.summit.dp.workflow.infrastructure.harness.ExecutionIdentity;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** 浏览器敏感操作审批：把待批准的内置浏览器调用登记为一条 {@code PROMISE} 卡片。 */
@Service
@RequiredArgsConstructor
public class BrowserApprovalRegistrar {

    private final ToolCallRegistrar registrar;
    private final ToolCallConverter converter;

    /**
     * 登记待审批的浏览器敏感操作（唯一权威源），并推送统一卡片事件。
     *
     * @param execution 本次浏览器调用的框架上下文（提供 tool_call/execution 标识）
     * @param action    待批准的敏感动作名（审批卡标题与正文展示）
     * @param target    动作目标摘要（目标元素描述或脚本正文）
     */
    public void register(ToolExecution execution, String action, String target) {
        long sessionId = ExecutionIdentity.sessionId(execution);
        long executionId = Long.parseLong(execution.getExecutionId());
        registrar.registerPromise(ToolCallRegisterCommand.promise(
                execution.getId(), sessionId, executionId, execution.getToolDefinition().name(),
                ToolCallKind.BROWSER, "浏览器操作审批",
                converter.browserContent(action, target, execution.getArgs()),
                converter.rawInput(execution.getArgs())));
    }
}
