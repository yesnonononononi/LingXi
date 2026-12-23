package com.summit.dp.tools.baseTools.terminal;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.compact.TokenEstimator;
import com.summit.core.conversation.message.Message;
import com.summit.core.runtime.OutputBudget;
import com.summit.core.runtime.RuntimeEnvironment;
import com.summit.core.runtime.workspace.*;
import com.summit.core.tool.OutputTruncation;
import com.summit.core.tool.OutputTruncationMode;
import com.summit.core.tool.ToolDefinition;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.dp.toolcall.domain.model.ToolCallKeys;
import com.summit.dp.workflow.infrastructure.tools.arguments.ExecuteCommandRequest;
import com.summit.dp.workflow.infrastructure.tools.config.properties.CommandToolProperties;
import com.summit.dp.workflow.infrastructure.tools.terminal.CommandToolDefinitionExecutor;
import com.summit.dp.workflow.infrastructure.tools.terminal.output.TerminalOutputFormatter;
import com.summit.runtime.conversation.DefaultTokenizer;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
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
                .timeout(6_000L).maxOutput(100).executor(executor).build();

        ToolExecuteResult result = executor.execute(ToolExecution.builder().id("call").executionId("1")
                .toolDefinition(definition).workspace(workspace).attributes(Map.of()).eventMetaData(Map.of())
                .args(toJson(ExecuteCommandRequest.builder().command(command).build())).build());

        assertTrue(result.isSuccess());
        verify(commands).execute(CommandRequest.builder(command)
                .workDir(".")
                .charset(StandardCharsets.UTF_8)
                .timeout(Duration.ofSeconds(1))
                .outputBudget(OutputBudget.tokens(
                        CommandToolDefinitionExecutor.foregroundCaptureTokens(100, executor.getTokenizer()),
                        executor.getTokenizer()))
                .outputRetention(TerminalOutputFormatter.TERMINAL_RETENTION)
                .build());
    }

    @Test
    void successfulProcessCarriesItsZeroExitCodeWithoutChangingSuccessSemantics() throws Exception {
        Workspace workspace = mockedWorkspaceReturning(0, "ok");
        ToolDefinition<?> definition = ToolDefinition.builder().id("execute_command").name("execute_command")
                .timeout(6_000L).maxOutput(100).executor(executor).build();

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
                .timeout(6_000L).maxOutput(100).executor(executor).build();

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
        assertTrue(result.isOutputTruncated());
        // 截断场景保留退出码与 [OUTPUT_TRUNCATED] 提示，不改成 JSON（模型靠它读输出）。
        assertTrue(result.getToolOutput().contains("Exiting code :0"), result.getToolOutput());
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
        return runForeground(workspace, "{\"command\":\"echo ok\",\"description\":\"验证\"}");
    }

    private ToolExecuteResult runForeground(Workspace workspace, String args) throws Exception {
        ToolDefinition<?> definition = ToolDefinition.builder().id("execute_command").name("execute_command")
                .timeout(ExecuteCommandRequest.FOREGROUND_TOOL_TIMEOUT_MILLIS)
                .maxOutput(100).executor(executor).build();
        return executor.execute(ToolExecution.builder().id("call").executionId("1")
                .toolDefinition(definition).workspace(workspace).attributes(Map.of()).eventMetaData(Map.of())
                .args(args).build());
    }

    /** 模型声明的时限必须原样落到命令请求上：短命令要能自己提前收尾。 */
    @Test
    void declaredTimeoutReachesTheBridge() throws Exception {
        Workspace workspace = mockedWorkspaceReturning(0, "ok", false, false);

        ToolExecuteResult result = runForeground(workspace,
                "{\"command\":\"long job\",\"description\":\"慢活\",\"timeout\":30}");

        assertTrue(result.isSuccess(), result.getToolOutput());
        verify(workspace.bridge().commands()).execute(argThat(
                request -> Duration.ofSeconds(30).equals(request.timeout())));
    }

    /** 超过标定上限的声明值不会放宽时限：实际生效永远取 min(声明值, 上限)。 */
    @Test
    void declaredTimeoutAboveTheCeilingIsCappedNotGranted() throws Exception {
        Workspace workspace = mockedWorkspaceReturning(0, "ok", false, false);

        runForeground(workspace, "{\"command\":\"long job\",\"description\":\"要十分钟\",\"timeout\":600}");

        verify(workspace.bridge().commands()).execute(argThat(request ->
                Duration.ofSeconds(ExecuteCommandRequest.FOREGROUND_TIMEOUT_SECONDS).equals(request.timeout())));
    }

    /** 小于 1 秒的声明值是非法参数：回一句能自愈的中文，不得掉进框架的 IllegalArgumentException。 */
    @Test
    void declaredTimeoutBelowOneSecondIsRejectedWithoutRunningAnything() throws Exception {
        Workspace workspace = mockedWorkspaceReturning(0, "ok", false, false);

        ToolExecuteResult result = runForeground(workspace,
                "{\"command\":\"echo ok\",\"description\":\"零秒\",\"timeout\":0}");

        assertFalse(result.isSuccess());
        assertTrue(result.getToolOutput().contains("timeout"), result.getToolOutput());
        verifyNoInteractions(workspace.bridge().commands());
    }

    /** 超时回执必须带回已捕获输出与实际生效秒数，否则模型对超时只能盲猜。 */
    @Test
    void timeoutReceiptKeepsCapturedOutputAndNamesTheAppliedSeconds() throws Exception {
        ToolExecuteResult result = runForeground(mockedWorkspaceReturning(-1, "half done", false, true),
                "{\"command\":\"long job\",\"description\":\"超时\",\"timeout\":600}");

        assertFalse(result.isSuccess());
        String output = result.getToolOutput();
        assertTrue(output.contains("process timeout after "
                + ExecuteCommandRequest.FOREGROUND_TIMEOUT_SECONDS + "s"), output);
        assertTrue(output.contains("capped at"), "声明值被截顶必须说出口：" + output);
        assertTrue(output.contains("half done"), "已捕获输出必须随回执返回：" + output);
    }

    /** 后台任务的时限是进程寿命口径，模型声明的 timeout 不生效，但不能静默吞。 */
    @Test
    void backgroundSubmissionIgnoresDeclaredTimeoutAndSaysSo() throws Exception {
        com.summit.dp.workflow.infrastructure.tools.terminal.backend.BackendProcesser submitter =
                mock(com.summit.dp.workflow.infrastructure.tools.terminal.backend.BackendProcesser.class);
        when(submitter.submit(any())).thenReturn(77L);
        CommandToolDefinitionExecutor withBackground = new CommandToolDefinitionExecutor(
                new ObjectMapper(), null, submitter, new com.summit.dp.workflow.infrastructure.tools.config.properties.CommandToolProperties(), null);
        Workspace workspace = mockedWorkspaceReturning(0, "ok", false, false);
        ToolDefinition<?> definition = ToolDefinition.builder().id("execute_command").name("execute_command")
                .timeout(ExecuteCommandRequest.FOREGROUND_TOOL_TIMEOUT_MILLIS).maxOutput(100)
                .executor(withBackground).build();

        ToolExecuteResult result = withBackground.execute(ToolExecution.builder().id("call").executionId("1")
                .toolDefinition(definition).workspace(workspace)
                .eventMetaData(Map.of(com.summit.dp.execution.ExecutionEventMetadata.TURN_ID, "9"))
                .attributes(Map.of(com.summit.dp.execution.ExecutionAttributes.SESSION_ID, 1L))
                .args("{\"command\":\"build\",\"description\":\"后台构建\",\"background\":true,\"timeout\":60}")
                .build());

        assertTrue(result.isSuccess(), result.getToolOutput());
        assertTrue(result.getToolOutput().contains("timeout does not apply"), result.getToolOutput());
        verifyNoInteractions(workspace.bridge().commands());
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
                .timeout(6_000L).maxOutput(100).executor(executor).build();

        ToolExecuteResult result = executor.execute(ToolExecution.builder().id("call").executionId("1")
                .toolDefinition(definition).workspace(workspace).attributes(Map.of()).eventMetaData(Map.of())
                .args("{\"command\":\"Get-ChildItem\",\"shell\":\"pwsh\"}").build());

        assertTrue(result.isSuccess(), result.getToolOutput());
        verify(commands).execute(CommandRequest.builder("Get-ChildItem")
                .shell(ShellType.PWSH)
                .workDir(".")
                .charset(StandardCharsets.UTF_8)
                .timeout(Duration.ofSeconds(1))
                .outputBudget(OutputBudget.tokens(
                        CommandToolDefinitionExecutor.foregroundCaptureTokens(100, executor.getTokenizer()),
                        executor.getTokenizer()))
                .outputRetention(TerminalOutputFormatter.TERMINAL_RETENTION)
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
                .timeout(6_000L).maxOutput(100).executor(executor).build();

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
                .timeout(Duration.ofSeconds(ExecuteCommandRequest.FOREGROUND_TIMEOUT_SECONDS))
                .outputBudget(OutputBudget.tokens(
                        CommandToolDefinitionExecutor.foregroundCaptureTokens(100, executor.getTokenizer()),
                        executor.getTokenizer()))
                .outputRetention(TerminalOutputFormatter.TERMINAL_RETENTION)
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

    @Test
    void oversizedOutputRetainsTwentyPercentHeadAndEightyPercentTailWithinTokenBudget() throws Exception {
        DefaultTokenizer charTokenizer = new DefaultTokenizer(charCountEstimator());
        CommandToolDefinitionExecutor custom = new CommandToolDefinitionExecutor(
                new ObjectMapper(), null, null, new CommandToolProperties(), null, charTokenizer);

        StringBuilder logLines = new StringBuilder();
        for (int i = 1; i <= 40; i++) {
            logLines.append(String.format("line-%02d: ", i)).append("x".repeat(40)).append('\n');
        }
        Workspace workspace = mockedWorkspaceReturning(0, logLines.toString(), false, false);
        ToolDefinition<?> definition = ToolDefinition.builder().id("execute_command").name("execute_command")
                .timeout(6_000L).maxOutput(500).outputTruncation(OutputTruncation.HEAD_TAIL).executor(custom).build();

        ToolExecuteResult result = custom.execute(ToolExecution.builder().id("call").executionId("1")
                .toolDefinition(definition).workspace(workspace).attributes(Map.of()).eventMetaData(Map.of())
                .args("{\"command\":\"mvn test\",\"description\":\"跑测试\"}").build());

        assertTrue(result.isSuccess());
        assertTrue(result.isOutputTruncated());
        assertEquals(true, commandOutputOf(result).get("truncated"));
        String out = result.getToolOutput();
        assertTrue(charTokenizer.countText(out) <= 500, "总输出必须严控在 maxOutput token 内: " + charTokenizer.countText(out));
        assertTrue(out.startsWith("line-01:"), out);
        assertTrue(out.contains("[OUTPUT_TRUNCATED:"), out);
        assertTrue(out.contains("line-40:"), out);
        String lastLine = out.substring(out.lastIndexOf('\n') + 1);
        assertTrue(lastLine.startsWith("Exiting code :0"), out);
        assertTrue(lastLine.contains("shell exit code"), "退出码行必须声明它是外壳进程退出码，不能冒充命令成败：" + out);

        int markerStart = out.indexOf("\n...[OUTPUT_TRUNCATED:");
        int markerEnd = out.indexOf("]...\n", markerStart) + 5;
        String keptHead = out.substring(0, markerStart);
        String keptTail = out.substring(markerEnd);
        assertTrue(keptTail.length() > keptHead.length() * 2,
                "尾部 80% 应显著长于首部 20%: head=" + keptHead.length() + ", tail=" + keptTail.length());
    }

    @Test
    void timeoutReceiptTruncatesCapturedOutputByHeadTailWithinTokenBudget() throws Exception {
        DefaultTokenizer charTokenizer = new DefaultTokenizer(charCountEstimator());
        CommandToolDefinitionExecutor custom = new CommandToolDefinitionExecutor(
                new ObjectMapper(), null, null, new CommandToolProperties(), null, charTokenizer);

        String captured = "BOOT_LINE\n" + "M".repeat(2000) + "\nSTUCK_HERE";
        Workspace workspace = mockedWorkspaceReturning(-1, captured, false, true);
        ToolDefinition<?> definition = ToolDefinition.builder().id("execute_command").name("execute_command")
                .timeout(ExecuteCommandRequest.FOREGROUND_TOOL_TIMEOUT_MILLIS)
                .maxOutput(450).outputTruncation(OutputTruncation.HEAD_TAIL).executor(custom).build();

        ToolExecuteResult result = custom.execute(ToolExecution.builder().id("call").executionId("1")
                .toolDefinition(definition).workspace(workspace).attributes(Map.of()).eventMetaData(Map.of())
                .args("{\"command\":\"long job\",\"description\":\"超时\"}").build());

        assertFalse(result.isSuccess());
        String out = result.getToolOutput();
        assertTrue(charTokenizer.countText(out) <= 450, "超时回执也必须遵守 maxOutput 预算: " + charTokenizer.countText(out));
        assertTrue(out.contains("BOOT_LINE"), out);
        assertTrue(out.contains("STUCK_HERE"), out);
        assertTrue(out.contains("[OUTPUT_TRUNCATED:"), out);
        assertTrue(out.contains("manage_command"), out);
    }

    @Test
    void outputOverTenThousandCharsButUnderTenThousandTokensIsNotTruncated() throws Exception {
        String twelveThousandChars = "a".repeat(12_000);
        Workspace workspace = mockedWorkspaceReturning(0, twelveThousandChars, false, false);
        ToolDefinition<?> definition = ToolDefinition.builder().id("execute_command").name("execute_command")
                .timeout(6_000L).maxOutput(10_000).outputTruncation(OutputTruncation.HEAD_TAIL).executor(executor).build();

        ToolExecuteResult result = executor.execute(ToolExecution.builder().id("call").executionId("1")
                .toolDefinition(definition).workspace(workspace).attributes(Map.of()).eventMetaData(Map.of())
                .args("{\"command\":\"echo big\",\"description\":\"验证 token 口径\"}").build());

        assertTrue(result.isSuccess());
        assertFalse(result.isOutputTruncated());
        assertEquals(false, commandOutputOf(result).get("truncated"));
        assertTrue(result.getToolOutput().startsWith(twelveThousandChars));
    }

    private static TokenEstimator charCountEstimator() {
        return new TokenEstimator() {
            @Override
            public int estimateText(String text) {
                return text == null ? 0 : text.length();
            }

            @Override
            public int estimateMessages(List<Message> messages) {
                return 0;
            }
        };
    }

    private ToolExecution execution(String command, String description, Workspace workspace) {
        ExecuteCommandRequest request = ExecuteCommandRequest.builder().command(command).description(description).build();
        ToolDefinition<?> definition = ToolDefinition.builder().id("execute_command").name("execute_command")
                .maxOutput(100).timeout(ExecuteCommandRequest.FOREGROUND_TOOL_TIMEOUT_MILLIS).executor(executor).build();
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
                .maxOutput(100).timeout(6_000L).executor(executor).build();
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
