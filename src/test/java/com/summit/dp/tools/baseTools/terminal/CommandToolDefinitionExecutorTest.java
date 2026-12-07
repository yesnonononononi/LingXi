package com.summit.dp.tools.baseTools.terminal;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.runtime.RuntimeEnvironment;
import com.summit.core.runtime.workspace.*;
import com.summit.core.tool.ToolDefinition;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.dp.toolcall.domain.model.ToolCallKeys;
import com.summit.dp.workflow.infrastructure.tools.arguments.ExecuteCommandRequest;
import com.summit.dp.workflow.infrastructure.tools.terminal.CommandToolDefinitionExecutor;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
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
        return mockedWorkspaceReturning(exitCode, output, false, false);
    }

    /**
     * 前台跑完的命令必须自报 {@code commandOutput}：退出码只到框架层、输出文本是给模型读的，
     * 前端要显示退出码只能靠这份元数据。截断分支同理，且两者都不是 null。
     */
    @Test
    void completedProcessCarriesExitCodeAndTruncationInToolMetaData() throws Exception {
        ToolExecuteResult ok = runForeground(mockedWorkspaceReturning(0, "ok", false, false));

        Map<String, Object> okOutput = commandOutputOf(ok);
        assertEquals(0, okOutput.get("exitCode"), "退出码 0 是有效值，不能被当成缺失");
        assertEquals(false, okOutput.get("truncated"));
        assertEquals(0, ok.getExitCode());

        ToolExecuteResult failed = runForeground(mockedWorkspaceReturning(2, "boom", false, false));

        Map<String, Object> failedOutput = commandOutputOf(failed);
        assertEquals(2, failedOutput.get("exitCode"), "非零退出码必须原样自报");
        assertFalse(failed.isSuccess(), "框架 code 语义不变：非零退出码仍算失败");
    }

    @Test
    void truncatedOutputIsMarkedInToolMetaDataWithoutChangingTheModelFacingText() throws Exception {
        ToolExecuteResult result = runForeground(mockedWorkspaceReturning(0, "partial", true, false));

        assertEquals(true, commandOutputOf(result).get("truncated"));
        // 输出文本形态不变：截断只追加中文提示，不改成 JSON（模型靠它读输出）。
        assertFalse(result.getToolOutput().contains("Exiting code"), result.getToolOutput());
        assertTrue(result.getToolOutput().contains("[OUTPUT_TRUNCATED]"), result.getToolOutput());
    }

    /**
     * 超时不是「跑完了」：不给 {@code commandOutput}。给了就意味着前端拿一个空退出码，
     * 要么画成 0 要么留白，两种都是假信息。
     */
    @Test
    void timedOutProcessCarriesNoCommandOutput() throws Exception {
        ToolExecuteResult result = runForeground(mockedWorkspaceReturning(-1, "partial", false, true));

        assertFalse(result.isSuccess());
        assertTrue(result.getToolMetaData() == null
                || !result.getToolMetaData().containsKey(ToolCallKeys.COMMAND_OUTPUT), "超时不得自报退出码");
    }

    private ToolExecuteResult runForeground(Workspace workspace) throws Exception {
        ToolDefinition<?> definition = ToolDefinition.builder().id("execute_command").name("execute_command")
                .timeout(1L).maxOutput(100).executor(executor).build();
        return executor.execute(ToolExecution.builder().id("call").executionId("1")
                .toolDefinition(definition).workspace(workspace).attributes(Map.of()).eventMetaData(Map.of())
                .args("{\"command\":\"echo ok\",\"description\":\"验证\"}").build());
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> commandOutputOf(ToolExecuteResult result) {
        assertNotNull(result.getToolMetaData(), "工具元数据不得为 null");
        Object commandOutput = result.getToolMetaData().get(ToolCallKeys.COMMAND_OUTPUT);
        assertInstanceOf(Map.class, commandOutput, "命令执行摘要必须挂在 commandOutput 下");
        return (Map<String, Object>) commandOutput;
    }

    private Workspace mockedWorkspaceReturning(int exitCode, String output, boolean truncated, boolean timedOut)
            throws Exception {
        Workspace workspace = mock(Workspace.class);
        WorkspaceBridge bridge = mock(WorkspaceBridge.class);
        WorkspaceCommands commands = mock(WorkspaceCommands.class);
        when(workspace.runtimeEnvironment()).thenReturn(RuntimeEnvironment.builder()
                .charset(StandardCharsets.UTF_8).build());
        when(workspace.bridge()).thenReturn(bridge);
        when(bridge.commands()).thenReturn(commands);
        when(workspace.workDir()).thenReturn(".");
        when(commands.execute(any(CommandRequest.class)))
                .thenReturn(new WorkspaceCommands.CommandResult(exitCode, output, truncated, timedOut));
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
