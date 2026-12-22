package com.summit.dp.workflow.infrastructure.policy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.runtime.workspace.Workspace;
import com.summit.core.tool.ToolDefinition;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.core.tool.ToolExecutor;
import com.summit.dp.tools.application.port.ToolCatalog;
import com.summit.dp.workflow.infrastructure.memory.MemorySettings;
import com.summit.dp.workflow.infrastructure.tools.file.PathFileToolExecutor;
import com.summit.dp.workflow.infrastructure.tools.file.delete.DeleteFileToolExecutor;
import com.summit.dp.workflow.infrastructure.tools.file.edit.EditFileToolExecutor;
import com.summit.dp.workflow.infrastructure.tools.file.read.ReadFileToolExecutor;
import com.summit.dp.workflow.infrastructure.tools.file.write.WriteFileToolExecutor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;

import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MemoryWriteGuardPolicyTest {

    @TempDir
    Path tempDir;

    private final ObjectMapper mapper = new ObjectMapper();
    private Path projectDir;
    private Path userMemoryFile;
    private MemoryWriteGuardPolicy policy;

    @BeforeEach
    void setUp() {
        projectDir = tempDir.resolve("workspace");
        userMemoryFile = tempDir.resolve("home/.lingxi/memory/user/memory.md");
        MemorySettings settings = new MemorySettings();
        settings.getUser().setLocation(userMemoryFile.toString());
        policy = new MemoryWriteGuardPolicy(mapper, settings);
    }

    @Test
    void blocksWriteAndEditOnProjectWikiAndRedirectsToWriteWiki() throws Exception {
        ToolExecuteResult writeBlocked = policy.onBeforeToolExecution(
                call(ToolCatalog.WRITE_FILE, ".lingxi/memory/wiki/记忆系统.md"));
        assertNotNull(writeBlocked);
        assertFalse(writeBlocked.isSuccess());
        assertTrue(writeBlocked.getToolOutput().contains("write_wiki"), writeBlocked.getToolOutput());
        assertTrue(writeBlocked.getToolOutput().contains("记忆系统.md"), writeBlocked.getToolOutput());

        ToolExecuteResult nestedBlocked = policy.onBeforeToolExecution(
                call(ToolCatalog.EDIT_FILE, ".lingxi/memory/wiki/sub/模块.md"));
        assertNotNull(nestedBlocked);
        assertFalse(nestedBlocked.isSuccess());
        assertTrue(nestedBlocked.getToolOutput().contains("sub/模块.md"), nestedBlocked.getToolOutput());
    }

    @Test
    void allowsDeleteAndReadOnProjectWiki() throws Exception {
        assertNull(policy.onBeforeToolExecution(call(ToolCatalog.DELETE_FILE, ".lingxi/memory/wiki/记忆系统.md")));
        assertNull(policy.onBeforeToolExecution(call(ToolCatalog.READ_FILE, ".lingxi/memory/wiki/记忆系统.md")));
    }

    @Test
    void blocksWriteAndEditOnUserMemoryAndRedirectsToWriteUserMemory() throws Exception {
        ToolExecuteResult writeBlocked = policy.onBeforeToolExecution(
                call(ToolCatalog.WRITE_FILE, userMemoryFile.toString()));
        assertNotNull(writeBlocked);
        assertFalse(writeBlocked.isSuccess());
        assertTrue(writeBlocked.getToolOutput().contains("write_user_memory"), writeBlocked.getToolOutput());

        ToolExecuteResult editBlocked = policy.onBeforeToolExecution(
                call(ToolCatalog.EDIT_FILE, userMemoryFile.toString()));
        assertNotNull(editBlocked);
        assertFalse(editBlocked.isSuccess());
        assertTrue(editBlocked.getToolOutput().contains("write_user_memory"), editBlocked.getToolOutput());
    }

    @Test
    void allowsRegularWorkspaceFilesAndWorkMemory() throws Exception {
        assertNull(policy.onBeforeToolExecution(call(ToolCatalog.WRITE_FILE, "src/Main.java")));
        assertNull(policy.onBeforeToolExecution(call(ToolCatalog.WRITE_FILE, ".lingxi/memory/work/2026-11-27.md")));
    }

    @Test
    void runsBeforeFileSecurityAndApprovalPolicies() {
        assertTrue(policy.order() < new FileWriteApprovalPolicy(null, null, null).order());
        assertTrue(policy.order() < new FileSecurityPolicy(null, null).order());
    }

    private ToolExecution call(String toolName, String path) throws Exception {
        Workspace workspace = mock(Workspace.class);
        when(workspace.workDir()).thenReturn(projectDir.toString());
        when(workspace.resolve(anyString())).thenAnswer(inv -> {
            Path p = Path.of(inv.getArgument(0, String.class));
            return p.isAbsolute() ? p : projectDir.resolve(p);
        });
        return ToolExecution.builder()
                .workspace(workspace)
                .args(mapper.writeValueAsString(Map.of("path", path)))
                .toolDefinition(ToolDefinition.builder().name(toolName).id(toolName)
                        .executor(executorFor(toolName)).maxOutput(100).timeout(5L).build())
                .build();
    }

    /** 策略按执行器自述的文件操作判定，测试也用真实执行器（只问操作，不跑 execute）。 */
    private static ToolExecutor executorFor(String toolName) {
        Class<? extends PathFileToolExecutor> type = switch (toolName) {
            case ToolCatalog.WRITE_FILE -> WriteFileToolExecutor.class;
            case ToolCatalog.EDIT_FILE -> EditFileToolExecutor.class;
            case ToolCatalog.DELETE_FILE -> DeleteFileToolExecutor.class;
            case ToolCatalog.READ_FILE -> ReadFileToolExecutor.class;
            default -> throw new IllegalArgumentException("测试没有登记该工具: " + toolName);
        };
        return Mockito.mock(type, Mockito.CALLS_REAL_METHODS);
    }
}
