package com.summit.lx.tools.baseTools.terminal;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.runtime.OutputBudget;
import com.summit.core.runtime.RuntimeEnvironment;
import com.summit.core.runtime.workspace.CommandRequest;
import com.summit.core.runtime.workspace.Workspace;
import com.summit.core.runtime.workspace.WorkspaceBridge;
import com.summit.core.runtime.workspace.WorkspaceCommands;
import com.summit.core.tool.ToolDefinition;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.lx.execution.ExecutionAttributes;
import com.summit.lx.execution.ExecutionEventMetadata;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.task.domain.model.Task;
import com.summit.lx.workflow.infrastructure.tools.arguments.ExecuteCommandRequest;
import com.summit.lx.workflow.infrastructure.tools.config.AnnotatedToolTestDefinitions;
import com.summit.lx.workflow.infrastructure.tools.config.properties.CommandToolProperties;
import com.summit.lx.workflow.infrastructure.tools.terminal.CommandToolDefinitionExecutor;
import com.summit.lx.workflow.infrastructure.tools.terminal.backend.BackendProcesser;
import com.summit.lx.workflow.infrastructure.tools.terminal.backend.ManageCommandToolExecutor;
import com.summit.lx.workflow.infrastructure.tools.terminal.output.TerminalOutputFormatter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CommandBackgroundTimeoutTest {
    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withUserConfiguration(BindingConfiguration.class);

    @Test
    void defaultsToThirtyMinutes() {
        context.run(application -> {
            assertNull(application.getStartupFailure());
            assertEquals(Duration.ofMinutes(30), application.getBean(CommandToolProperties.class).getBackgroundTimeout());
        });
    }

    @Test
    void configuredDurationReachesOnlyBackgroundSubmission() {
        context.withPropertyValues("lingxi.tools.command.background-timeout=45m").run(application -> {
            assertNull(application.getStartupFailure());
            CommandToolProperties properties = application.getBean(CommandToolProperties.class);
            assertEquals(Duration.ofMinutes(45), properties.getBackgroundTimeout());
            verifyTimeoutRouting(properties, 2700L);
        });
    }

    @Test
    void defaultDurationReachesBackgroundSubmission() throws Exception {
        verifyTimeoutRouting(new CommandToolProperties(), 1800L);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0s", "-1s", "500ms"})
    void rejectsDurationsThatCannotProvideAPositiveSecondDeadline(String duration) {
        context.withPropertyValues("lingxi.tools.command.background-timeout=" + duration).run(application -> {
            assertNotNull(application.getStartupFailure());
            Throwable cause = application.getStartupFailure();
            while (cause.getCause() != null) cause = cause.getCause();
            assertInstanceOf(ClientException.class, cause);
            assertEquals("后台任务超时时长不能小于 1 秒", cause.getMessage());
        });
    }

    @Test
    void acceptsOneSecondAndRejectsNull() {
        CommandToolProperties properties = new CommandToolProperties();
        properties.setBackgroundTimeout(Duration.ofSeconds(1));
        assertEquals(Duration.ofSeconds(1), properties.getBackgroundTimeout());
        assertThrows(ClientException.class, () -> properties.setBackgroundTimeout(null));
    }

    private void verifyTimeoutRouting(CommandToolProperties properties, long expectedSeconds) throws Exception {
        BackendProcesser background = mock(BackendProcesser.class);
        Workspace workspace = mock(Workspace.class);
        WorkspaceBridge bridge = mock(WorkspaceBridge.class);
        WorkspaceCommands commands = mock(WorkspaceCommands.class);
        when(workspace.runtimeEnvironment()).thenReturn(RuntimeEnvironment.builder().charset(StandardCharsets.UTF_8).build());
        when(workspace.workDir()).thenReturn(".");
        when(workspace.bridge()).thenReturn(bridge);
        when(bridge.commands()).thenReturn(commands);
        when(background.submit(any(BackendProcesser.Submission.class))).thenReturn(123L);
        when(commands.execute(any(CommandRequest.class)))
                .thenReturn(new WorkspaceCommands.CommandResult(0, "test", false, false));
        ToolDefinition<CommandToolDefinitionExecutor> definition = AnnotatedToolTestDefinitions.create(CommandToolDefinitionExecutor.class, new CommandToolDefinitionExecutor(new ObjectMapper(), null, background, properties, null));
        assertEquals(ExecuteCommandRequest.FOREGROUND_TOOL_TIMEOUT_MILLIS, definition.timeout(),
                "注解时限（毫秒）= （标定上限 + 框架余量）× 1000");
        assertEquals(300_000L, AnnotatedToolTestDefinitions.create(ManageCommandToolExecutor.class, new ManageCommandToolExecutor(new ObjectMapper(), null)).timeout());

        ToolExecution call = ToolExecution.builder().id("call").executionId("100").turnId("execution")
                .toolDefinition(definition).workspace(workspace)
                .attributes(Map.of(ExecutionAttributes.SESSION_ID, 10L))
                .eventMetaData(Map.of(ExecutionEventMetadata.TURN_ID, "20"))
                .args("{\"command\":\"echo test\",\"intention\":\"验证时限\",\"background\":true}").build();
        ToolExecuteResult result = definition.executor().execute(call);
        assertTrue(result.isSuccess(), result.getToolOutput());
        verify(background).submit(argThat(submission -> submission.sessionId() == 10L
                && submission.turnId() == 20L
                && submission.executionId() == 100L
                && "验证时限".equals(submission.intention())
                && Duration.ofSeconds(expectedSeconds).equals(submission.command().timeout())
                && OutputBudget.chars(Task.MAX_OUTPUT).equals(submission.command().outputBudget())
                && TerminalOutputFormatter.TERMINAL_RETENTION.equals(submission.command().outputRetention())));
        verifyNoInteractions(commands);

        call.setArgs("{\"command\":\"echo test\",\"intention\":\"验证时限\",\"background\":false}");
        assertTrue(definition.executor().execute(call).isSuccess());
        verify(commands).execute(argThat(request -> "echo test".equals(request.command())
                && Duration.ofSeconds(ExecuteCommandRequest.FOREGROUND_TIMEOUT_SECONDS).equals(request.timeout())
                && request.outputBudget() instanceof OutputBudget.Tokens tokens
                && tokens.maxTokens() <= 10_000
                && tokens.maxTokens() > 9_900
                && TerminalOutputFormatter.TERMINAL_RETENTION.equals(request.outputRetention())));
        verifyNoMoreInteractions(background);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(CommandToolProperties.class)
    static class BindingConfiguration { }
}
