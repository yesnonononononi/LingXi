package com.summit.dp.workflow.infrastructure.policy;

import com.summit.core.runtime.loop.LoopInterceptor;
import com.summit.core.runtime.workspace.ShellType;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.dp.execution.UnattendedGuard;
import com.summit.dp.sandbox_security.application.CommandRiskClassifier;
import com.summit.dp.sandbox_security.application.TerminalSecurityPolicy;
import com.summit.dp.sandbox_security.domain.model.SecurityAction;
import com.summit.dp.sandbox_security.domain.model.SecurityDecision;
import com.summit.dp.shared.model.AgentPermissionMode;
import com.summit.dp.toolcall.application.convert.ToolCallConverter;
import com.summit.dp.toolcall.domain.model.ToolCallKind;
import com.summit.dp.workflow.application.decision.ApprovalCardRegistrar;
import com.summit.dp.workflow.infrastructure.tools.arguments.ExecuteCommandRequest;
import com.summit.dp.workflow.infrastructure.tools.arguments.ToolArgumentException;
import com.summit.dp.workflow.infrastructure.tools.arguments.ToolArgumentReader;
import com.summit.dp.workflow.infrastructure.tools.terminal.CommandShell;
import com.summit.dp.workflow.infrastructure.tools.terminal.CommandToolDefinitionExecutor;
import lombok.RequiredArgsConstructor;

/**
 * 命令执行前的业务裁决：参数解析、权限档位、终端安全规则逐项判定，需要人工批准时登记审批卡并挂起。
 *
 * <p>禁止与待审批都在「进入命令执行器之前」收口：拒绝时返回错误结果，需批准时返回挂起结果，
 * 两者都不会真正起命令。<code>security</code> 可为空，表示不挂终端安全规则。</p>
 */
@RequiredArgsConstructor
public class CommandApprovalPolicy implements LoopInterceptor {

    private final ApprovalCardRegistrar approvalCards;
    private final ToolCallConverter converter;
    private final TerminalSecurityPolicy security;

    /** 与旧策略接口的默认次序一致：排在业务侧其余负次序的前置判断之后。 */
    @Override
    public int order() {
        return 0;
    }

    @Override
    public ToolExecuteResult onBeforeToolExecution(ToolExecution execution) {
        if (execution.getToolDefinition() == null
                || !(execution.getToolDefinition().executor() instanceof CommandToolDefinitionExecutor)) {
            return null;
        }
        ExecuteCommandRequest request;
        try {
            request = ToolArgumentReader.read(execution.getArgs(), ExecuteCommandRequest.class);
        } catch (ToolArgumentException e) {
            // 解析不出参数就判断不了风险，也就不能放行：拒绝并让模型按 schema 重新发起。
            return ToolExecuteResult.err("Failed to parse command arguments; execution rejected: " + e.getMessage());
        }
        String command = request.getCommand();
        if (command == null || command.isBlank()) {
            return null;
        }

        ShellType shell;
        try {
            // 审批卡记录的就是「批准后真正要用的」解释器，与执行侧同一处解析。
            shell = CommandShell.resolve(request, execution.getWorkspace());
        } catch (IllegalArgumentException unsupported) {
            return ToolExecuteResult.err(unsupported.getMessage());
        }
        AgentPermissionMode mode = AgentPermissionMode.from(execution.getAttributes());
        if (!mode.allowsTerminalTools()) {
            return ToolExecuteResult.err("Terminal commands are prohibited in Read-Only Review mode");
        }
        // 非法 timeout 在审批前就必须拒：否则用户点完批准，执行侧才因同一参数失败。
        // 判据不在这里重写，直接复用执行侧的收口方法，两边不可能漂开。
        try {
            CommandToolDefinitionExecutor.effectiveTimeout(request, execution.getToolDefinition().timeout());
        } catch (ToolArgumentException invalid) {
            return ToolExecuteResult.err(invalid.getMessage());
        }
        SecurityDecision decision = security == null ? null : security.evaluate(command, mode);
        if (decision != null && decision.action() == SecurityAction.DENY) {
            return ToolExecuteResult.err(decision.describe());
        }
        // 完全放行是明确的免审批选择，不能再由命令文本的风险判定覆盖。
        if (mode.bypassesCommandApproval()) {
            return null;
        }
        CommandRiskClassifier.Risk risk = CommandRiskClassifier.assess(command);
        // 其余档位的高危审批不能被允许规则跳过。
        boolean ask = risk == CommandRiskClassifier.Risk.CRITICAL
                || (decision == null ? requiresApproval(mode, risk) : decision.action() == SecurityAction.ASK);
        if (!ask) {
            return null;
        }
        ToolExecuteResult unattended = UnattendedGuard.reject(execution.getAttributes(), "manual command approval: " + command);
        if (unattended != null) {
            return unattended;
        }

        if (execution.getWorkspace() == null || shell == null) {
            return ToolExecuteResult.err("Command execution environment is unavailable; cannot request approval");
        }
        approvalCards.register(execution, ToolCallKind.COMMAND, "命令审批",
                converter.commandContent(command, execution.getWorkspace().workDir(),
                        shell.id(), execution.getWorkspace().id(), execution.getArgs()));
        return ToolExecuteResult.promise("Command has not been executed yet; waiting for user approval: " + command);
    }

    private static boolean requiresApproval(AgentPermissionMode mode, CommandRiskClassifier.Risk risk) {
        if (mode.bypassesCommandApproval()) {
            return false;
        }
        if (mode.requiresPerCommandApproval()) {
            return true;
        }
        return mode.requiresDangerousCommandApproval() && risk == CommandRiskClassifier.Risk.ELEVATED;
    }
}
