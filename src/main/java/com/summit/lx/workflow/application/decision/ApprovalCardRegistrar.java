package com.summit.lx.workflow.application.decision;

import com.summit.core.tool.ToolExecution;
import com.summit.lx.toolcall.application.command.ToolCallRegisterCommand;
import com.summit.lx.toolcall.application.convert.ToolCallConverter;
import com.summit.lx.toolcall.application.service.ToolCallRegistrar;
import com.summit.lx.toolcall.domain.model.ToolCallKind;
import com.summit.lx.workflow.infrastructure.harness.ExecutionIdentity;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 审批卡片的统一登记器：把待人工批准的调用登记为一条 {@code PROMISE} 卡片（唯一权威源），
 * 并推送统一卡片事件。
 *
 * <p>与形态无关的四件事收敛在这里：执行身份、工具名、输入载荷、登记。标题与 {@code content}
 * 载荷由调用方（判定要不要挂起的那条策略）给出 —— 卡片上写什么属于判据的一部分，
 * 和判据写在一处才看得出全貌。</p>
 */
@Service
@RequiredArgsConstructor
public class ApprovalCardRegistrar {

    private final ToolCallRegistrar registrar;
    private final ToolCallConverter converter;

    /**
     * 登记一条待审批的 {@code PROMISE} 卡片。
     *
     * @param execution 本次调用的框架上下文（提供 tool_call / execution 标识与工作空间）
     * @param kind      卡片形态：前端据此选渲染器，也是批准后取 {@link ApprovalKindHandler} 的键
     * @param title     卡片标题
     * @param content   多态内容块 JSON（含 {@code kind}，由 {@link ToolCallConverter} 按形态拼）
     */
    public void register(ToolExecution execution, ToolCallKind kind, String title, String content) {
        long sessionId = ExecutionIdentity.sessionId(execution);
        long executionId = Long.parseLong(execution.getExecutionId());
        registrar.registerPromise(ToolCallRegisterCommand.promise(
                execution.getId(), sessionId, executionId, execution.getToolDefinition().name(),
                kind, title, content, converter.rawInput(execution.getArgs())));
    }
}
