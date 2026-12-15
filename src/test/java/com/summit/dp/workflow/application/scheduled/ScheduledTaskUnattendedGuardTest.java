package com.summit.dp.workflow.application.scheduled;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.agent.AgentRequest;
import com.summit.core.agent.AgentRuntimeParameters;
import com.summit.core.agent.Execution;
import com.summit.core.runtime.RuntimeEnvironment;
import com.summit.core.runtime.loop.InterceptorResult;
import com.summit.core.runtime.loop.LoopContext;
import com.summit.core.runtime.loop.LoopMessages;
import com.summit.core.runtime.workspace.OsType;
import com.summit.core.runtime.workspace.ShellType;
import com.summit.core.runtime.workspace.Workspace;
import com.summit.core.tool.*;
import com.summit.dp.execution.ExecutionAttributes;
import com.summit.dp.goal.application.GoalService;
import com.summit.dp.session.domain.model.Session;
import com.summit.dp.session.domain.model.SessionSource;
import com.summit.dp.session.domain.repo.SessionRepository;
import com.summit.dp.toolcall.application.convert.ToolCallConverter;
import com.summit.dp.toolcall.application.service.ToolCallRegistrar;
import com.summit.dp.tools.ToolListProcessorTestSupport;
import com.summit.dp.tools.application.port.ToolCatalog;
import com.summit.dp.tools.application.service.OrchestrationRole;
import com.summit.dp.tools.application.service.ToolListProcessor;
import com.summit.dp.tools.application.service.ToolProcessingContext;
import com.summit.dp.user_configs.application.policy.AgentPermissionMode;
import com.summit.dp.workflow.application.decision.CommandApprovalRegistrar;
import com.summit.dp.workflow.application.decision.FileWriteApprovalRegistrar;
import com.summit.dp.workflow.infrastructure.agentflow.ReadOnlyReviewJudge;
import com.summit.dp.workflow.infrastructure.agentflow.ReviewEvidenceCollector;
import com.summit.dp.workflow.infrastructure.goal.GoalAcceptanceRunner;
import com.summit.dp.workflow.infrastructure.goal.GoalGapDelivery;
import com.summit.dp.workflow.infrastructure.goal.GoalVerifierInterceptor;
import com.summit.dp.workflow.infrastructure.memory.ExecutionContextExtractor;
import com.summit.dp.workflow.infrastructure.memory.MemoryDistillationContextLoader;
import com.summit.dp.workflow.infrastructure.policy.CommandPolicyConfig;
import com.summit.dp.workflow.infrastructure.policy.FileWriteApprovalPolicy;
import com.summit.dp.workflow.infrastructure.tools.plan.CreatePlanTool;
import com.summit.dp.workflow.infrastructure.tools.require_choice.RequireChoiceToolExecutor;
import com.summit.dp.workflow.infrastructure.tools.terminal.CommandToolDefinitionExecutor;
import com.summit.dp.workspace.domain.repository.WorkspaceRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 定时任务无人值守安全边界测试：覆盖权限解析放宽、交互/协作工具裁剪、审批降级直拒、
 * 目标挂起跳过与旁路记忆沉淀隔离。
 */
class ScheduledTaskUnattendedGuardTest {

    @TempDir
    Path tempDir;

    @Test
    void scheduledPermissionModeDefaultsToReadOnlyAndRejectsApprovalRequired() {
        assertEquals(AgentPermissionMode.READ_ONLY_REVIEW, AgentPermissionMode.parseForScheduledTask(null));
        assertEquals(AgentPermissionMode.READ_ONLY_REVIEW, AgentPermissionMode.parseForScheduledTask(" "));
        assertEquals(AgentPermissionMode.READ_ONLY_REVIEW,
                AgentPermissionMode.parseForScheduledTask("READ_ONLY_REVIEW"));
        assertEquals(AgentPermissionMode.DELEGATED_APPROVAL,
                AgentPermissionMode.parseForScheduledTask("DELEGATED_APPROVAL"));
        assertEquals(AgentPermissionMode.FULL_ACCESS, AgentPermissionMode.parseForScheduledTask("FULL_ACCESS"));
        assertThrows(IllegalArgumentException.class,
                () -> AgentPermissionMode.parseForScheduledTask("APPROVAL_REQUIRED"));
    }

    @Test
    void unattendedModeForbidsPlanChoiceAndCollaborationTools() {
        ToolListProcessor processor = ToolListProcessorTestSupport.create();
        ToolProcessingContext context = ToolProcessingContext.builder()
                .defaultAgent(true)
                .role(OrchestrationRole.ROOT)
                .delegationEnabled(true)
                .teamId(99L)
                .permissionMode(AgentPermissionMode.READ_ONLY_REVIEW)
                .unattended(true)
                .build();

        var spec = processor.processSpec(List.of(ToolCatalog.CALL_SUB_AGENT, ToolCatalog.CREATE_PLAN,
                ToolCatalog.REQUIRE_CHOICE, ToolCatalog.READ_FILE), context);

        assertTrue(spec.getForbiddenTools().containsAll(List.of(
                ToolCatalog.CREATE_PLAN,
                ToolCatalog.REQUIRE_CHOICE,
                ToolCatalog.CALL_SUB_AGENT,
                ToolCatalog.PEEK_TEAMMATE_STATE,
                ToolCatalog.SEND_MAIL_TO_AGENT
        )));
    }

    @Test
    void unattendedCommandPolicyRejectsWithoutRegisteringApproval() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        ToolCallRegistrar registrar = mock(ToolCallRegistrar.class);
        ToolExecutionPolicy policy = new CommandPolicyConfig()
                .commandApprovalPolicy(new CommandApprovalRegistrar(registrar, new ToolCallConverter(mapper)));

        Workspace workspace = mock(Workspace.class);
        when(workspace.workDir()).thenReturn(tempDir.toString());
        when(workspace.runtimeEnvironment()).thenReturn(RuntimeEnvironment.builder()
                .osType(OsType.WINDOWS).shellType(ShellType.POWERSHELL).build());
        Map<String, Object> attributes = new HashMap<>(AgentPermissionMode.toAttributes(AgentPermissionMode.DELEGATED_APPROVAL));
        attributes.put(ExecutionAttributes.UNATTENDED, Boolean.TRUE);
        attributes.put(ExecutionAttributes.SESSION_ID, "100");

        ToolExecution execution = ToolExecution.builder()
                .workspace(workspace)
                .executionId("200")
                .id("tool-cmd")
                .toolDefinition(ToolDefinition.<CommandToolDefinitionExecutor>builder()
                        .id(ToolCatalog.EXECUTE_COMMAND)
                        .name(ToolCatalog.EXECUTE_COMMAND)
                        .maxOutput(1000)
                        .timeout(30L)
                        .executor(new CommandToolDefinitionExecutor(mapper))
                        .build())
                .args(mapper.writeValueAsString(Map.of("command", "rm -rf /tmp/demo")))
                .attributes(attributes)
                .build();

        ToolExecuteResult result = policy.beforeExecution(execution);

        assertNotNull(result);
        assertFalse(result.isSuccess());
        assertFalse(result.isPromise());
        verifyNoInteractions(registrar);
    }

    @Test
    void unattendedFileWriteOutsideWorkspaceRejectsWithoutRegisteringApproval() {
        FileWriteApprovalRegistrar registrar = mock(FileWriteApprovalRegistrar.class);
        FileWriteApprovalPolicy policy = new FileWriteApprovalPolicy(new ObjectMapper(), registrar);

        Workspace workspace = mock(Workspace.class);
        when(workspace.resolveInside(anyString()))
                .thenThrow(new com.summit.core.exception.OutWorkSpaceException("outside"));
        Map<String, Object> attributes = new HashMap<>(AgentPermissionMode.toAttributes(AgentPermissionMode.DELEGATED_APPROVAL));
        attributes.put(ExecutionAttributes.UNATTENDED, Boolean.TRUE);

        ToolExecution execution = ToolExecution.builder()
                .workspace(workspace)
                .executionId("201")
                .id("tool-write")
                .toolDefinition(ToolDefinition.builder()
                        .id(ToolCatalog.WRITE_FILE)
                        .name(ToolCatalog.WRITE_FILE)
                        .executor(mock(ToolExecutor.class))
                        .maxOutput(1000)
                        .timeout(30L)
                        .build())
                .args("{\"path\":\"/outside/secret.txt\",\"content\":\"x\"}")
                .attributes(attributes)
                .build();

        ToolExecuteResult result = policy.beforeExecution(execution);

        assertNotNull(result);
        assertFalse(result.isSuccess());
        assertFalse(result.isPromise());
        verifyNoInteractions(registrar);
    }

    @Test
    void unattendedInteractiveToolsAndGoalVerifierAndMemoryDistillAreBlocked() {
        ObjectMapper mapper = new ObjectMapper();
        ToolCallRegistrar registrar = mock(ToolCallRegistrar.class);
        ToolCallConverter converter = new ToolCallConverter(mapper);
        CreatePlanTool planTool = new CreatePlanTool(mapper, registrar, converter);
        RequireChoiceToolExecutor choiceTool = new RequireChoiceToolExecutor(registrar, converter, mapper);

        ToolExecution unattendedExec = ToolExecution.builder()
                .executionId("300")
                .id("tool-ui")
                .args("{}")
                .attributes(Map.of(ExecutionAttributes.UNATTENDED, Boolean.TRUE))
                .build();

        ToolExecuteResult planResult = planTool.execute(unattendedExec);
        ToolExecuteResult choiceResult = choiceTool.execute(unattendedExec);
        assertFalse(planResult.isPromise());
        assertFalse(planResult.isSuccess());
        assertFalse(choiceResult.isPromise());
        assertFalse(choiceResult.isSuccess());
        verifyNoInteractions(registrar);

        GoalService goalService = mock(GoalService.class);
        GoalVerifierInterceptor verifier = new GoalVerifierInterceptor(
                goalService, mock(GoalAcceptanceRunner.class), mock(GoalGapDelivery.class),
                mock(ReadOnlyReviewJudge.class), mock(ReviewEvidenceCollector.class));
        Execution exec = Execution.builder()
                .id("300")
                .agentRequest(AgentRequest.builder()
                        .runtimeParameters(AgentRuntimeParameters.builder()
                                .attributes(Map.of(ExecutionAttributes.UNATTENDED, Boolean.TRUE))
                                .build())
                        .build())
                .build();
        LoopMessages loopMessages = mock(LoopMessages.class);
        when(loopMessages.getExecution()).thenReturn(exec);
        LoopContext loopContext = mock(LoopContext.class);
        when(loopContext.getLoopMessages()).thenReturn(loopMessages);

        assertEquals(InterceptorResult.NONE, verifier.onBeforeComplete(loopContext));
        verifyNoInteractions(goalService);

        SessionRepository sessionRepository = mock(SessionRepository.class);
        when(sessionRepository.findById(500L)).thenReturn(Optional.of(Session.builder()
                .id(500L)
                .rootSessionId(Session.ROOT_SESSION_ID)
                .source(SessionSource.SCHEDULED)
                .scheduledTaskId(1L)
                .build()));
        ExecutionContextExtractor extractor = mock(ExecutionContextExtractor.class);
        MemoryDistillationContextLoader loader = new MemoryDistillationContextLoader(
                extractor, sessionRepository, mock(WorkspaceRepository.class));

        assertTrue(loader.load("300", 500L).isEmpty());
        verifyNoInteractions(extractor);
    }
}
