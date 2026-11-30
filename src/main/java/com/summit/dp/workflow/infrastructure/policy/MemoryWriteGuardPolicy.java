package com.summit.dp.workflow.infrastructure.policy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.core.tool.ToolExecutionPolicy;
import com.summit.dp.toolcall.domain.model.ToolCallKeys;
import com.summit.dp.tools.application.port.ToolCatalog;
import com.summit.dp.workflow.infrastructure.memory.MemorySettings;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.Set;

/**
 * 记忆写入口收口策略：禁止通用文件写工具（{@code write_file}/{@code edit_file}）直接改动项目 wiki
 * 或用户级长期记忆文件，统一导流至 {@code write_wiki}（整篇）/ {@code edit_wiki}（局部）/
 * {@code write_user_memory}。
 *
 * <p>显式放行 {@code delete_file} 与只读工具，保留废弃 wiki 的清理出口，不把删除能力锁死。</p>
 */
@Component
@RequiredArgsConstructor
public class MemoryWriteGuardPolicy implements ToolExecutionPolicy {

    private static final Set<String> GUARDED_WRITE_TOOLS = Set.of(ToolCatalog.WRITE_FILE, ToolCatalog.EDIT_FILE);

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
    public ToolExecuteResult beforeExecution(ToolExecution execution) {
        if (execution == null || execution.getToolDefinition() == null) {
            return null;
        }
        String toolName = execution.getToolDefinition().name() == null
                ? null : execution.getToolDefinition().name().trim();
        if (toolName == null || !GUARDED_WRITE_TOOLS.contains(toolName)) {
            return null;
        }
        String path = readPath(execution.getArgs());
        if (path == null || path.isBlank()) {
            return null;
        }
        Path target = resolveTarget(execution, path);
        if (target == null) {
            return null;
        }
        if (isUserMemoryFile(target)) {
            return ToolExecuteResult.err("用户级长期记忆文件（" + path + "）禁止使用 write_file/edit_file 直接修改，"
                    + "请改用 write_user_memory 工具（支持 append=true 追加或 append=false 覆写），"
                    + "以便自动执行容量检查与单次精简。");
        }
        Path wikiRoot = resolveWikiRoot(execution);
        if (wikiRoot != null && target.startsWith(wikiRoot)) {
            String suggestedName = !target.equals(wikiRoot)
                    ? wikiRoot.relativize(target).toString().replace('\\', '/')
                    : "模块名.md";
            return ToolExecuteResult.err("项目记忆 wiki 目录（" + settings.getWiki().getRelativeLocation()
                    + "）禁止使用 write_file/edit_file 直接修改，请改用 write_wiki（整篇 CREATE/OVERRIDE/APPEND）"
                    + "或 edit_wiki（局部 REPLACE/INSERT/DELETE）工具（wikiName 传相对路径如 "
                    + suggestedName + "），以便自动刷新索引并触发容量与重名检查。");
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

    private Path resolveTarget(ToolExecution execution, String path) {
        try {
            if (execution.getWorkspace() != null) {
                return execution.getWorkspace().resolve(path).toAbsolutePath().normalize();
            }
            Path raw = Path.of(path);
            return raw.isAbsolute() ? raw.toAbsolutePath().normalize() : null;
        } catch (RuntimeException unusable) {
            return null;
        }
    }

    private String readPath(String args) {
        if (args == null || args.isBlank()) {
            return null;
        }
        try {
            JsonNode node = objectMapper.readTree(args);
            return node != null && node.hasNonNull(ToolCallKeys.PATH)
                    ? node.get(ToolCallKeys.PATH).asText() : null;
        } catch (Exception unreadable) {
            return null;
        }
    }
}
