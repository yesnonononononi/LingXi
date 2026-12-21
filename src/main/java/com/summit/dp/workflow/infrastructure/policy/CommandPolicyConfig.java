package com.summit.dp.workflow.infrastructure.policy;

import com.summit.core.runtime.workspace.ShellType;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecutionPolicy;
import com.summit.dp.execution.UnattendedGuard;
import com.summit.dp.sandbox_security.application.CommandRiskClassifier;
import com.summit.dp.sandbox_security.application.TerminalSecurityPolicy;
import com.summit.dp.sandbox_security.domain.model.SecurityAction;
import com.summit.dp.sandbox_security.domain.model.SecurityDecision;
import com.summit.dp.toolcall.application.convert.ToolCallConverter;
import com.summit.dp.toolcall.domain.model.ToolCallKind;
import com.summit.dp.user_configs.application.policy.AgentPermissionMode;
import com.summit.dp.workflow.application.decision.ApprovalCardRegistrar;
import com.summit.dp.workflow.infrastructure.tools.arguments.ExecuteCommandRequest;
import com.summit.dp.workflow.infrastructure.tools.arguments.ToolArgumentException;
import com.summit.dp.workflow.infrastructure.tools.arguments.ToolArgumentReader;
import com.summit.dp.workflow.infrastructure.tools.terminal.CommandShell;
import com.summit.dp.workflow.infrastructure.tools.terminal.CommandToolDefinitionExecutor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 审批由业务侧统一裁决，登记后暂停执行，批准后才进入命令执行器。 */
@Configuration(proxyBeanMethods = false)
public class CommandPolicyConfig {

    /** 本业务的挂起话题：框架不知道它的含义，前端按它渲染审批卡片。 */
    public static final String APPROVAL_TOPIC = "command.approval";

    public ToolExecutionPolicy commandApprovalPolicy(ApprovalCardRegistrar approvalCards, ToolCallConverter converter) {
        return commandApprovalPolicy(approvalCards, converter, null);
    }

    @Bean
    public ToolExecutionPolicy commandApprovalPolicy(ApprovalCardRegistrar approvalCards, ToolCallConverter converter,
                                                     TerminalSecurityPolicy security) {
        return execution -> {
            if (execution.getToolDefinition() == null
                    || !(execution.getToolDefinition().executor() instanceof CommandToolDefinitionExecutor)) {
                return null;
            }


            ExecuteCommandRequest request;
            try {
                request = ToolArgumentReader.read(execution.getArgs(), ExecuteCommandRequest.class);
            } catch (ToolArgumentException e) {
                // 解析不出参数就判断不了风险，也就不能放行：拒绝并让模型按 schema 重新发起。
                return ToolExecuteResult.err("命令参数无法解析，已拒绝执行：" + e.getMessage());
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
                return ToolExecuteResult.err("只读审阅模式下禁止执行终端命令");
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
            ToolExecuteResult unattended = UnattendedGuard.reject(execution.getAttributes(), "命令人工审批：" + command);
            if (unattended != null) {
                return unattended;
            }

            if (execution.getWorkspace() == null || shell == null) {
                return ToolExecuteResult.err("命令执行环境不可用，无法发起审批");
            }
            approvalCards.register(execution, ToolCallKind.COMMAND, "命令审批",
                    converter.commandContent(command, execution.getWorkspace().workDir(),
                            shell.id(), execution.getWorkspace().id(), execution.getArgs()));
            return ToolExecuteResult.promise("命令尚未执行，正在等待用户批准：" + command);
        };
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
