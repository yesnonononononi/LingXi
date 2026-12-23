package com.summit.dp.workflow.infrastructure.policy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.exception.OutWorkSpaceException;
import com.summit.core.runtime.loop.LoopInterceptor;
import com.summit.core.runtime.workspace.Workspace;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.dp.execution.UnattendedGuard;
import com.summit.dp.toolcall.application.convert.ToolCallConverter;
import com.summit.dp.toolcall.domain.model.ToolCallKind;
import com.summit.dp.shared.model.AgentPermissionMode;
import com.summit.dp.workflow.application.decision.ApprovalCardRegistrar;
import com.summit.dp.workflow.infrastructure.tools.file.FileMutationTools;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 越界写入审批：写类工具要改工作区外的文件时，先登记卡片再挂起等待用户批准。
 *
 * <p>边界判定复用执行器那条 {@code resolveInside} —— 两边各写一套判据时，会出现
 * 「策略认为越界、执行器认为没越界」这种批了也跑不通的卡片。反过来，工作区内的改动
 * 一律直通，不打扰用户。</p>
 */
@Component
@RequiredArgsConstructor
public class FileWriteApprovalPolicy implements LoopInterceptor {

    private final ObjectMapper objectMapper;
    private final ApprovalCardRegistrar approvalCards;
    private final ToolCallConverter converter;

    /**
     * 越界判定与命令审批互不相干，但仍要给出自己的次序：
     * 并列时先后只取决于 Spring 的注入顺序，不可依赖。
     */
    @Override
    public int order() {
        return -800;
    }

    @Override
    public ToolExecuteResult onBeforeToolExecution(ToolExecution execution) {
        if (execution.getToolDefinition() == null
                || !FileMutationTools.contains(execution.getToolDefinition().name())) {
            return null;
        }
        // 完全访问档就是用户的明确授权，无需逐次批准。
        if (AgentPermissionMode.from(execution.getAttributes()).allowsOutsideWorkspace()) {
            return null;
        }
        String path = FilePathTargets.readPath(objectMapper, execution.getArgs());
        if (path == null || path.isBlank()) {
            // 参数缺失不属于审批范围：交给执行器按自己的参数校验报错。
            return null;
        }
        Workspace workspace = execution.getWorkspace();
        if (workspace == null) {
            // 没有工作区就谈不上「越界」，审批卡也无从带上工作目录：直接拒绝而不是放行。
            return ToolExecuteResult.err("File modification environment is unavailable; cannot request approval");
        }
        if (!isOutsideWorkspace(workspace, path)) {
            return null;
        }
        ToolExecuteResult unattended = UnattendedGuard.reject(execution.getAttributes(), "out-of-workspace write approval: " + path);
        if (unattended != null) {
            return unattended;
        }
        approvalCards.register(execution, ToolCallKind.FILE_WRITE, "文件改动审批",
                converter.fileWriteContent(path, workspace.workDir(), workspace.id(), execution.getArgs()));
        return ToolExecuteResult.promise("File modification has not been executed yet; waiting for user approval: " + path);
    }

    /** 与执行器同一处边界判定：解析不出工作区内的路径即为越界。 */
    private boolean isOutsideWorkspace(Workspace workspace, String path) {
        try {
            workspace.resolveInside(path);
            return false;
        } catch (OutWorkSpaceException outside) {
            return true;
        } catch (RuntimeException unusable) {
            // 路径本身非法（含空字符等）：交给执行器报错，不在策略层猜它算不算越界。
            return false;
        }
    }
}
