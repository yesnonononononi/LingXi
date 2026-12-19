package com.summit.dp.workflow.infrastructure.tools.sub_agent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.core.tool.ToolExecutor;
import com.summit.dp.workflow.infrastructure.tools.arguments.ToolArgumentReader;
import lombok.NonNull;

/**
 * Agent 委派工具抽象父类：收敛 {@code call_sub_agent} 与 {@code call_external_agent} 共用的参数解析、
 * 必填任务校验、工作目录归一化、根会话身份解析与统一异常边界，避免重复造轮子。
 *
 * @param <A> 子类声明的工具参数类型
 */
public abstract class AbstractAgentDelegationTool<A> implements ToolExecutor {

    protected final SubAgentToolScope toolScope;

    protected AbstractAgentDelegationTool(SubAgentToolScope toolScope) {
        this.toolScope = toolScope;
    }

    @Override
    public @NonNull ToolExecuteResult execute(ToolExecution toolExecution) {
        try {
            String args = toolExecution.getArgs();
            if (args == null || args.isBlank()) {
                return ToolExecuteResult.err("工具参数需要非空");
            }
            A argument = ToolArgumentReader.read(args, argumentType());
            ToolExecuteResult argumentError = validateArgument(argument);
            if (argumentError != null) {
                return argumentError;
            }
            String workDir = resolveWorkDir(extractWorkDir(argument), toolExecution);
            return doDelegate(toolExecution, argument, workDir);
        } catch (Exception e) {
            return ToolExecuteResult.err("工具执行遇到错误:" + e);
        }
    }

    protected abstract Class<A> argumentType();

    protected abstract String extractTask(A argument);

    protected abstract String extractWorkDir(A argument);

    /** 子类特定目标校验（如本地 agentId 或外部 peerKey）；返回 {@code null} 表示通过。 */
    protected abstract ToolExecuteResult validateTargetArgument(A argument);

    /** 参数与工作目录均校验完毕后的具体委派执行。 */
    protected abstract ToolExecuteResult doDelegate(ToolExecution toolExecution, A argument, String workDir)
            throws JsonProcessingException;

    private ToolExecuteResult validateArgument(A argument) {
        ToolExecuteResult targetError = validateTargetArgument(argument);
        if (targetError != null) {
            return targetError;
        }
        String task = extractTask(argument);
        if (task == null || task.isBlank()) {
            return ToolExecuteResult.err("未说明需要委派的具体任务");
        }
        return null;
    }

    protected String resolveWorkDir(String requestedWorkDir, ToolExecution toolExecution) {
        if (requestedWorkDir != null && !requestedWorkDir.isBlank()) {
            return requestedWorkDir;
        }
        if (toolExecution.getWorkspace() != null && toolExecution.getWorkspace().workDir() != null) {
            return toolExecution.getWorkspace().workDir();
        }
        Long rootSessionId = toolScope.resolveRootSessionId(toolExecution);
        return toolScope.resolveParentCwd(rootSessionId);
    }
}
