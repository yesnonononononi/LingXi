package com.summit.dp.workflow.infrastructure.policy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.runtime.loop.LoopInterceptor;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.dp.sandbox_security.application.FileRuleMatcher;
import com.summit.dp.workflow.infrastructure.memory.MemorySettings;
import com.summit.dp.workflow.infrastructure.tools.file.PathFileToolExecutor;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.nio.file.Path;

/**
 * 记忆写入口收口策略：禁止通用文件写工具直接改动项目 wiki 或用户级长期记忆文件，
 * 统一导流至 {@code write_wiki}（整篇）/ {@code edit_wiki}（局部）/ {@code write_user_memory}。
 *
 * <p>判据来自执行器自述的 {@link PathFileToolExecutor#fileOperation()}，本类不持有工具名单：
 * 只有写类文件工具受限，删除与只读工具照旧放行，保留废弃 wiki 的清理出口。</p>
 */
@Component
@RequiredArgsConstructor
public class MemoryWriteGuardPolicy implements LoopInterceptor {

    private final ObjectMapper objectMapper;
    private final MemorySettings settings;

    /**
     * 早于 {@link FileSecurityPolicy}（-820）与 {@link FileWriteApprovalPolicy}（-800）：
     * 写记忆文件直接提示改用专用工具，不再误弹越界审批卡。
     */
    @Override
    public int order() {
        return -830;
    }

    @Override
    public ToolExecuteResult onBeforeToolExecution(ToolExecution execution) {
        if (execution == null || execution.getToolDefinition() == null) {
            return null;
        }
        if (!(execution.getToolDefinition().executor() instanceof PathFileToolExecutor tool)
                || tool.fileOperation() != FileRuleMatcher.Operation.WRITE) {
            return null;
        }
        String path = FilePathTargets.readPath(objectMapper, execution.getArgs());
        if (path == null || path.isBlank()) {
            return null;
        }
        Path target = FilePathTargets.resolve(execution.getWorkspace(), path);
        if (target == null) {
            return null;
        }
        if (isUserMemoryFile(target)) {
            return ToolExecuteResult.err("User-level long-term memory file (" + path + ") cannot be modified directly with write_file/edit_file; "
                    + "use write_user_memory (append=true to append or append=false to overwrite) "
                    + "so capacity checks and single-pass compaction run automatically.");
        }
        Path wikiRoot = resolveWikiRoot(execution);
        if (wikiRoot != null && target.startsWith(wikiRoot)) {
            String suggestedName = !target.equals(wikiRoot)
                    ? wikiRoot.relativize(target).toString().replace('\\', '/')
                    : "module-name.md";
            return ToolExecuteResult.err("Project memory wiki directory (" + settings.getWiki().getRelativeLocation()
                    + ") cannot be modified directly with write_file/edit_file; use write_wiki (full-file CREATE/OVERRIDE/APPEND) "
                    + "or edit_wiki (partial REPLACE/INSERT/DELETE) with a relative wikiName such as "
                    + suggestedName + " so the index refreshes and capacity/duplicate checks run automatically.");
        }
        return null;
    }

    private boolean isUserMemoryFile(Path target) {
        String userLocation = settings.getUser().getLocation();
        if (userLocation == null || userLocation.isBlank()) {
            return false;
        }
        try {
            Path userMemory = Path.of(userLocation).toAbsolutePath().normalize();
            return target.equals(userMemory);
        } catch (RuntimeException invalid) {
            return false;
        }
    }

    private Path resolveWikiRoot(ToolExecution execution) {
        if (execution.getWorkspace() == null || execution.getWorkspace().workDir() == null
                || execution.getWorkspace().workDir().isBlank()) {
            return null;
        }
        String relativeLocation = settings.getWiki().getRelativeLocation();
        if (relativeLocation == null || relativeLocation.isBlank()) {
            return null;
        }
        try {
            return Path.of(execution.getWorkspace().workDir()).toAbsolutePath().normalize()
                    .resolve(relativeLocation).normalize();
        } catch (RuntimeException invalid) {
            return null;
        }
    }
}
