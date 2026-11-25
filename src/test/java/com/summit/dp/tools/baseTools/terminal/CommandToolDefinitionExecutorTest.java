package com.summit.dp.tools.baseTools.terminal;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.runtime.RuntimeEnvironment;
import com.summit.core.runtime.workspace.*;
import com.summit.core.tool.ToolDefinition;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.dp.workflow.infrastructure.tools.arguments.ExecuteCommandRequest;
import com.summit.dp.workflow.infrastructure.tools.terminal.CommandToolDefinitionExecutor;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 终端执行器的所有返回路径都必须把模型声明的 {@code intention} 放进 toolMetaData
 * （随 ToolCallEndEvent.metaData 广播）；模型未填时省略键，绝不放 null 值。
 */
class CommandToolDefinitionExecutorTest {

    private final CommandToolDefinitionExecutor executor =
            new CommandToolDefinitionExecutor(new ObjectMapper());

    @Test
    void rawModelCommandIsPassedToBridgeWithoutBusinessShellWrapping() throws Exception {
        String command = "$value = 'A B'; Write-Output $value | Select-Object -First 1";
        Workspace workspace = mock(Workspace.class);
        WorkspaceBridge bridge = mock(WorkspaceBridge.class);
        WorkspaceCommands commands = mock(WorkspaceCommands.class);
        // 自定义 Bridge 负责 shell，业务执行路径只需要输出编码。
        when(workspace.runtimeEnvironment()).thenReturn(RuntimeEnvironment.builder()
                .charset(StandardCharsets.UTF_8).build());
        when(workspace.bridge()).thenReturn(bridge);
        when(bridge.commands()).thenReturn(commands);
        when(workspace.workDir()).thenReturn(".");
        when(commands.execute(any(CommandRequest.class)))
                .thenReturn(new WorkspaceCommands.CommandResult(0, "A B", false, false));
        ToolDefinition<?> definition = ToolDefinition.builder().id("execute_command").name("execute_command")
                .timeout(1L).maxOutput(100).executor(executor).build();

        ToolExecuteResult result = executor.execute(ToolExecution.builder().id("call").executionId("1")
                .toolDefinition(definition).workspace(workspace).attributes(Map.of()).eventMetaData(Map.of())
                .args(toJson(ExecuteCommandRequest.builder().command(command).build())).build());

        assertTrue(result.isSuccess());
        verify(commands).execute(CommandRequest.builder(command)
                .workDir(".")
                .charset(StandardCharsets.UTF_8)
                .timeout(Duration.ofSeconds(1))
                .maxOutputChars(100)
                .build());
    }

    @Test
    void successfulProcessCarriesItsZeroExitCodeWithoutChangingSuccessSemantics() throws Exception {
        Workspace workspace = mockedWorkspaceReturning(0, "ok");
        ToolDefinition<?> definition = ToolDefinition.builder().id("execute_command").name("execute_command")
                .timeout(1L).maxOutput(100).executor(executor).build();

        ToolExecuteResult result = executor.execute(ToolExecution.builder().id("call").executionId("1")
                .toolDefinition(definition).workspace(workspace).attributes(Map.of()).eventMetaData(Map.of())
                .args(toJson(ExecuteCommandRequest.builder().command("echo ok").build())).build());

        assertEquals(0, result.getExitCode(), "真实进程退出码 0 应原样填入 exitCode");
        assertEquals(1, result.getCode(), "框架 code 语义不变：执行成功仍为 1");
        assertTrue(result.isSuccess());
    }

    @Test
    void failingProcessCarriesItsNonZeroExitCodeWithoutFlippingSuccessSemantics() throws Exception {
        Workspace workspace = mockedWorkspaceReturning(1, "boom");
        ToolDefinition<?> definition = ToolDefinition.builder().id("execute_command").name("execute_command")
                .timeout(1L).maxOutput(100).executor(executor).build();

        ToolExecuteResult result = executor.execute(ToolExecution.builder().id("call").executionId("1")
                .toolDefinition(definition).workspace(workspace).attributes(Map.of()).eventMetaData(Map.of())
                .args(toJson(ExecuteCommandRequest.builder().command("false").build())).build());

        assertEquals(1, result.getExitCode(), "真实进程退出码 1 应原样填入 exitCode");
        assertEquals(0, result.getCode(), "框架 code 语义不变：执行失败仍为 0");
        assertFalse(result.isSuccess());
    }

    private Workspace mockedWorkspaceReturning(int exitCode, String output) throws Exception {
        Workspace workspace = mock(Workspace.class);
        WorkspaceBridge bridge = mock(WorkspaceBridge.class);
        WorkspaceCommands commands = mock(WorkspaceCommands.class);
        when(workspace.runtimeEnvironment()).thenReturn(RuntimeEnvironment.builder()
                .charset(StandardCharsets.UTF_8).build());
        when(workspace.bridge()).thenReturn(bridge);
        when(bridge.commands()).thenReturn(commands);
        when(workspace.workDir()).thenReturn(".");
        when(commands.execute(any(CommandRequest.class)))
                .thenReturn(new WorkspaceCommands.CommandResult(exitCode, output, false, false));
        return workspace;
    }

    @Test
    void requestedShellRunsInThatInterpreter() throws Exception {
        Workspace workspace = mock(Workspace.class);
        WorkspaceBridge bridge = mock(WorkspaceBridge.class);
        WorkspaceCommands commands = mock(WorkspaceCommands.class);
        when(workspace.runtimeEnvironment()).thenReturn(RuntimeEnvironment.builder()
                .osType(OsType.WINDOWS).shellType(ShellType.CMD).charset(StandardCharsets.UTF_8).build());
        when(workspace.bridge()).thenReturn(bridge);
        when(bridge.commands()).thenReturn(commands);
        when(workspace.workDir()).thenReturn(".");
        when(commands.execute(any(CommandRequest.class)))
                .thenReturn(new WorkspaceCommands.CommandResult(0, "ok", false, false));
        ToolDefinition<?> definition = ToolDefinition.builder().id("execute_command").name("execute_command")
                .timeout(1L).maxOutput(100).executor(executor).build();

        ToolExecuteResult result = executor.execute(ToolExecution.builder().id("call").executionId("1")
                .toolDefinition(definition).workspace(workspace).attributes(Map.of()).eventMetaData(Map.of())
                .args("{\"command\":\"Get-ChildItem\",\"shell\":\"pwsh\"}").build());

        assertTrue(result.isSuccess(), result.getToolOutput());
        verify(commands).execute(CommandRequest.builder("Get-ChildItem")
                .shell(ShellType.PWSH)
                .workDir(".")
                .charset(StandardCharsets.UTF_8)
                .timeout(Duration.ofSeconds(1))
                .maxOutputChars(100)
                .build());
    }

    @Test
    void shellThatDoesNotBelongToThisPlatformIsRejectedBeforeRunningAnything() throws Exception {
        Workspace workspace = mock(Workspace.class);
        WorkspaceBridge bridge = mock(WorkspaceBridge.class);
        WorkspaceCommands commands = mock(WorkspaceCommands.class);
        when(workspace.runtimeEnvironment()).thenReturn(RuntimeEnvironment.builder()
                .osType(OsType.WINDOWS).shellType(ShellType.CMD).charset(StandardCharsets.UTF_8).build());
        when(workspace.bridge()).thenReturn(bridge);
        when(bridge.commands()).thenReturn(commands);
        when(workspace.workDir()).thenReturn(".");
        ToolDefinition<?> definition = ToolDefinition.builder().id("execute_command").name("execute_command")
                .timeout(1L).maxOutput(100).executor(executor).build();

        ToolExecuteResult result = executor.execute(ToolExecution.builder().id("call").executionId("1")
                .toolDefinition(definition).workspace(workspace).attributes(Map.of()).eventMetaData(Map.of())
                .args("{\"command\":\"ls\",\"shell\":\"bash\"}").build());

        assertFalse(result.isSuccess());
        assertTrue(result.getToolOutput().contains("bash"), result.getToolOutput());
        verifyNoInteractions(commands);
    }

    @Test
    void anApprovedHighRiskCommandReachesTheMockBridgeWithoutASecondHardBlock() throws Exception {
        Workspace workspace = mockedWorkspaceReturning(0, "mocked approval replay");
        when(workspace.runtimeEnvironment()).thenReturn(RuntimeEnvironment.builder()
                .shellType(ShellType.BASH).charset(StandardCharsets.UTF_8).build());
        when(workspace.bridge().commands().execute(any(CommandRequest.class)))
                .thenReturn(new WorkspaceCommands.CommandResult(0, "mocked approval replay", false, false));
        ToolExecuteResult result = executor.execute(execution("rm -rf /", "清空根目录", workspace));

        assertTrue(result.isSuccess(), result.getToolOutput());
        assertEquals("清空根目录", result.getToolMetaData().get(ExecuteCommandRequest.META_INTENTION));
        verify(workspace.bridge().commands()).execute(CommandRequest.builder("rm -rf /")
                .shell(ShellType.BASH)
                .workDir(".")
                .charset(StandardCharsets.UTF_8)
                .timeout(Duration.ofSeconds(240))
                .maxOutputChars(100)
                .build());
    }

    @Test
    void blankCommandWithoutDescriptionOmitsTheKey() {
        ToolExecuteResult result = executor.execute(execution("  ", null));

        assertFalse(result.isSuccess());
        assertTrue(result.getToolMetaData() == null || result.getToolMetaData().isEmpty());
    }

    @Test
    void interruptIsReportedAsInterruptedAndKeepsItsMark() throws Exception {
        Workspace workspace = mock(Workspace.class);
        WorkspaceBridge bridge = mock(WorkspaceBridge.class);
        WorkspaceCommands commands = mock(WorkspaceCommands.class);
        when(workspace.runtimeEnvironment()).thenReturn(RuntimeEnvironment.builder()
                .shellType(ShellType.BASH).charset(StandardCharsets.UTF_8).build());
        when(workspace.bridge()).thenReturn(bridge);
        when(bridge.commands()).thenReturn(commands);
        when(workspace.workDir()).thenReturn(".");
        when(commands.execute(any(CommandRequest.class)))
                .thenThrow(new InterruptedException("stop requested"));

        ToolExecuteResult result = executor.execute(execution("sleep 600", "长时间等待", workspace));

        assertFalse(result.isSuccess());
        assertTrue(Thread.currentThread().isInterrupted(), "打断标记必须保留，否则上层看不到取消");
        Thread.interrupted();
        assertEquals("command interrupted before it completed", result.getToolOutput());
    }

    private ToolExecution execution(String command, String description, Workspace workspace) {
        ExecuteCommandRequest request = ExecuteCommandRequest.builder().command(command).description(description).build();
        ToolDefinition<?> definition = ToolDefinition.builder().id("execute_command").name("execute_command")
                .maxOutput(100).timeout(240L).executor(executor).build();
        return ToolExecution.builder()
                .id("call-1")
                .toolDefinition(definition)
                .executionId("1")
                .turnId("1")
                .workspace(workspace)
                .args(toJson(request))
                .build();
    }

    private ToolExecution execution(String command, String description) {
        ExecuteCommandRequest request = ExecuteCommandRequest.builder().command(command).description(description).build();
        ToolDefinition<?> definition = ToolDefinition.builder().id("execute_command").name("execute_command")
                .maxOutput(100).timeout(1L).executor(executor).build();
        Workspace workspace = new Workspace() {
            @Override
            public String id() {
                return "w";
            }

            @Override
            public RuntimeEnvironment runtimeEnvironment() {
                return RuntimeEnvironment.builder().shellType(ShellType.BASH).build();
            }

            @Override
            public String workDir() {
                return ".";
            }

            @Override
            public Path resolve(String path) {
                return Path.of(path);
            }
        };
        return ToolExecution.builder()
                .id("call-1")
                .toolDefinition(definition)
                .executionId("1")
                .turnId("1")
                .workspace(workspace)
                .args(toJson(request))
                .build();
    }

    private String toJson(ExecuteCommandRequest request) {
        try {
            return new ObjectMapper().writeValueAsString(Map.of(
                    "command", request.getCommand(),
                    "description", request.getDescription() == null ? "" : request.getDescription()));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
