package com.summit.lx.workflow.application.decision;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.agent.AgentRequest;
import com.summit.core.agent.AgentRuntimeParameters;
import com.summit.core.agent.Execution;
import com.summit.core.agent.ExecutionState;
import com.summit.core.agent.ToolSpec;
import com.summit.core.conversation.message.ToolMessageEntity;
import com.summit.core.runtime.loop.ExecutionRepository;
import com.summit.core.workspace.WorkspaceAccessMode;
import com.summit.ddd.application.vo.Result;
import com.summit.lx.agent.application.service.AgentService;
import com.summit.lx.agent.application.vo.AgentVO;
import com.summit.lx.execution.ExecutionAttributes;
import com.summit.lx.execution.application.service.ResumeDisposition;
import com.summit.lx.session.application.service.ModelContextService;
import com.summit.lx.session.application.service.SessionService;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.model.AgentPermissionMode;
import com.summit.lx.shared.vo.SessionVO;
import com.summit.lx.team.application.service.TeamService;
import com.summit.lx.toolcall.application.convert.ToolCallConverter;
import com.summit.lx.toolcall.domain.model.ToolCall;
import com.summit.lx.toolcall.domain.model.ToolCallAction;
import com.summit.lx.toolcall.domain.model.ToolCallStatus;
import com.summit.lx.toolcall.domain.model.ToolCallType;
import com.summit.lx.toolcall.domain.repo.ToolCallRepository;
import com.summit.lx.tools.ToolListProcessorTestSupport;
import com.summit.lx.tools.application.port.ToolCatalog;
import com.summit.lx.tools.application.service.ToolListProcessor;
import com.summit.lx.tools.application.service.ToolProcessingContext;
import com.summit.lx.workflow.application.chat.ExecutorPermissionResolver;
import com.summit.lx.workflow.application.lifecycle.ResumeAcceptancePort;
import com.summit.lx.workflow.application.lifecycle.ResumeTriggerType;
import com.summit.lx.workflow.application.lifecycle.UnresolvedToolSuspensionGate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** 计划书内嵌待拍板项的校验、回填、摘要差异与批准后解除临时只读压制定向单测。 */
class PlanDecisionAndReloadTest {

    private static final long CONVERSATION_ID = 10L;
    private static final long EXECUTION_ID = 20L;
    private static final long AGENT_ID = 30L;

    private final ObjectMapper mapper = new ObjectMapper();
    private final ToolCallConverter converter = new ToolCallConverter(mapper);
    private final ToolCallRepository toolCalls = mock(ToolCallRepository.class);
    private final ExecutionRepository executions = mock(ExecutionRepository.class);
    private final ModelContextService contexts = mock(ModelContextService.class);
    private final ResumeAcceptancePort resumePort = mock(ResumeAcceptancePort.class);
    private final SessionService sessionService = mock(SessionService.class);
    private final AgentService agentService = mock(AgentService.class);
    private final TeamService teamService = mock(TeamService.class);
    private final ToolListProcessor toolListProcessor = ToolListProcessorTestSupport.create();

    private ExecutorPermissionResolver permissionResolver;
    private PlanApprovalPermissionReloader reloader;
    private ImmediateSlotResolutionStrategy strategy;
    private DecisionCommandFactory commandFactory;
    private InteractionDecisionEngine engine;
    private VersionedDecisionContract contract;

    @BeforeEach
    void setup() {
        permissionResolver = new ExecutorPermissionResolver(agentService, teamService);
        reloader = new PlanApprovalPermissionReloader(sessionService, permissionResolver, toolListProcessor);
        strategy = new ImmediateSlotResolutionStrategy(
                converter, mock(ChoiceAnswersValidator.class), toolCalls, reloader);
        ApprovalKindHandlers handlers = new ApprovalKindHandlers(
                new CommandApprovalHandler(mock(ApprovedCommandRestorer.class), converter));
        commandFactory = new DecisionCommandFactory(converter, handlers);
        TransactionTemplate tx = mock(TransactionTemplate.class);
        doAnswer(invocation -> {
            invocation.<Consumer<TransactionStatus>>getArgument(0).accept(mock(TransactionStatus.class));
            return null;
        }).when(tx).executeWithoutResult(any());
        @SuppressWarnings("unchecked")
        ObjectProvider<ExecutionRepository> executionProvider = mock(ObjectProvider.class);
        when(executionProvider.getObject()).thenReturn(executions);
        when(resumePort.accept(EXECUTION_ID, ResumeTriggerType.APPROVAL_DECISION, null))
                .thenReturn(ResumeDisposition.QUEUED);
        engine = new InteractionDecisionEngine(toolCalls, converter, executionProvider, contexts, tx,
                resumePort, new UnresolvedToolSuspensionGate(toolCalls), strategy,
                mock(TwoPhaseApprovalStrategy.class), handlers, reloader);
        contract = new VersionedDecisionContract(converter);
        when(sessionService.findById(CONVERSATION_ID)).thenReturn(Result.success(
                SessionVO.builder().id(CONVERSATION_ID).executorAgentId(AGENT_ID).build()));
        stubAgentMode(AgentPermissionMode.APPROVAL_REQUIRED);
    }

    @Test
    void approveRejectsMissingOrBlankAndUnknownDecisionIds() {
        ToolCall card = planCardWithDecisions();
        Execution execution = planExecution(true);

        SlotDecisionCommand missing = commandFactory.assemble(new DecisionSubmission(
                CONVERSATION_ID, card, "cmd-1", 1L, 1L, ToolCallAction.APPROVE, "",
                Map.of("d1", "方案 A", "d2", "   "), null));
        assertThrows(ClientException.class,
                () -> strategy.prepareSlotResolutions(execution, List.of(card), missing, contract));

        SlotDecisionCommand unknown = commandFactory.assemble(new DecisionSubmission(
                CONVERSATION_ID, card, "cmd-2", 1L, 1L, ToolCallAction.APPROVE, "",
                Map.of("d1", "方案 A", "d2", "方案 B", "d9", "越界"), null));
        assertThrows(ClientException.class,
                () -> strategy.prepareSlotResolutions(execution, List.of(card), unknown, contract));
    }

    @Test
    void approveFormatsQuestionAnswersRoundTripsAndRejectAllowsPartialWithoutDecidedAt() {
        ToolCall card = planCardWithDecisions();
        Execution execution = planExecution(true);

        SlotDecisionCommand approve = commandFactory.assemble(new DecisionSubmission(
                CONVERSATION_ID, card, "cmd-a", 1L, 1L, ToolCallAction.APPROVE, "尽快实施",
                Map.of("d2", "是", "d1", "方案 A"), null));
        SlotResolutionItem approvedItem = strategy.prepareSlotResolutions(
                execution, List.of(card), approve, contract).getFirst();
        assertTrue(approvedItem.outputText().contains("- 选用哪种存储？ → 方案 A"));
        assertTrue(approvedItem.outputText().contains("- 是否保留旧接口？ → 是"));
        assertTrue(approvedItem.outputText().contains("补充说明：\n尽快实施"));
        assertFalse(approvedItem.outputText().contains("仍为「只读访问」"));
        assertEquals(Map.of("d1", "方案 A", "d2", "是"), converter.readDecisionAnswers(approvedItem.rawOutput()));
        assertTrue(approvedItem.rawOutput().contains("\"decidedAt\""));

        SlotDecisionCommand reject = commandFactory.assemble(new DecisionSubmission(
                CONVERSATION_ID, card, "cmd-r", 1L, 1L, ToolCallAction.REJECT, "重画架构",
                Map.of("d1", "方案 B"), null));
        SlotResolutionItem rejectedItem = strategy.prepareSlotResolutions(
                execution, List.of(card), reject, contract).getFirst();
        assertTrue(rejectedItem.outputText().startsWith("用户已拒绝该互动"));
        assertTrue(rejectedItem.outputText().contains("- 选用哪种存储？ → 方案 B"));
        assertTrue(rejectedItem.outputText().contains("修改意见：\n重画架构"));
        assertEquals(Map.of("d1", "方案 B"), converter.readDecisionAnswers(rejectedItem.rawOutput()));
        assertFalse(rejectedItem.rawOutput().contains("\"decidedAt\""));
    }

    @Test
    void commandDigestTracksDecisionAnswersIndependentlyOfMapOrderAndLeavesTwoPhaseUntouched() {
        ToolCall plan = planCardWithDecisions();
        Map<String, String> orderOne = new LinkedHashMap<>();
        orderOne.put("d1", "A");
        orderOne.put("d2", "B");
        Map<String, String> orderTwo = new LinkedHashMap<>();
        orderTwo.put("d2", "B");
        orderTwo.put("d1", "A");

        ImmediateDecision cmd1 = (ImmediateDecision) commandFactory.assemble(new DecisionSubmission(
                CONVERSATION_ID, plan, "cmd-same", 1L, 1L, ToolCallAction.APPROVE, "", orderOne, null));
        ImmediateDecision cmd2 = (ImmediateDecision) commandFactory.assemble(new DecisionSubmission(
                CONVERSATION_ID, plan, "cmd-same", 1L, 1L, ToolCallAction.APPROVE, "", orderTwo, null));
        ImmediateDecision cmd3 = (ImmediateDecision) commandFactory.assemble(new DecisionSubmission(
                CONVERSATION_ID, plan, "cmd-same", 1L, 1L, ToolCallAction.APPROVE, "",
                Map.of("d1", "C", "d2", "B"), null));
        assertEquals(cmd1.digest(), cmd2.digest());
        assertNotEquals(cmd1.digest(), cmd3.digest());

        ToolCall commandCard = ToolCall.builder().id("cmd-card").conversationId(CONVERSATION_ID)
                .executionId(EXECUTION_ID).toolName("execute_command").type(ToolCallType.PROMISE)
                .status(ToolCallStatus.PENDING).content("{\"kind\":\"COMMAND\",\"command\":\"ls\"}").build();
        TwoPhaseDecision tp1 = (TwoPhaseDecision) commandFactory.assemble(new DecisionSubmission(
                CONVERSATION_ID, commandCard, "cmd-tp", 1L, 1L, ToolCallAction.APPROVE, null, Map.of(), null));
        TwoPhaseDecision tp2 = (TwoPhaseDecision) commandFactory.assemble(new DecisionSubmission(
                CONVERSATION_ID, commandCard, "cmd-tp", 1L, 1L, ToolCallAction.APPROVE, null,
                Map.of("d1", "ignored"), null));
        assertEquals(tp1.digest(), tp2.digest());
    }

    @Test
    void approveUnlocksPlanModeInTransactionKeepingToolListIntactWhileRejectStaysReadOnly() {
        ToolCall card = planCardWithDecisions();
        Execution execution = planExecution(true);
        List<String> originalDeclared = List.copyOf(execution.getAgentRequest().getToolSpec().getToolList());
        List<String> originalDeferred = List.copyOf(execution.getAgentRequest().getToolSpec().getDeferredTools());
        when(toolCalls.findById(card.getId())).thenReturn(Optional.of(card));
        when(toolCalls.listByIds(List.of(card.getId()))).thenReturn(List.of(card));
        when(executions.findById(String.valueOf(EXECUTION_ID))).thenReturn(Optional.of(execution));

        SlotDecisionCommand approve = commandFactory.assemble(new DecisionSubmission(
                CONVERSATION_ID, card, "cmd-approve", 1L, 1L, ToolCallAction.APPROVE, "",
                Map.of("d1", "方案 A", "d2", "是"), null));
        engine.decide(approve, contract);

        verify(executions).save(execution);
        AgentRequest updated = execution.getAgentRequest();
        Map<String, Object> attrs = updated.runtimeParametersOrDefault().getAttributes();
        assertFalse(attrs.containsKey(ExecutionAttributes.PLAN_MODE));
        assertEquals(AgentPermissionMode.APPROVAL_REQUIRED, AgentPermissionMode.from(attrs));
        assertEquals(WorkspaceAccessMode.READ_WRITE, updated.getWorkspaceOptions().getAccessMode());
        assertEquals(originalDeclared, updated.getToolSpec().getToolList());
        assertEquals(originalDeferred, updated.getToolSpec().getDeferredTools());
        assertFalse(updated.getToolSpec().getForbiddenTools().contains(ToolCatalog.WRITE_FILE));
        assertFalse(updated.getToolSpec().getForbiddenTools().contains(ToolCatalog.EXECUTE_COMMAND));

        // 拒绝分支保持只读压制不动
        ToolCall rejectCard = planCardWithDecisions();
        Execution rejectExec = planExecution(true);
        when(toolCalls.findById(rejectCard.getId())).thenReturn(Optional.of(rejectCard));
        when(toolCalls.listByIds(List.of(rejectCard.getId()))).thenReturn(List.of(rejectCard));
        when(executions.findById(String.valueOf(EXECUTION_ID))).thenReturn(Optional.of(rejectExec));

        SlotDecisionCommand reject = commandFactory.assemble(new DecisionSubmission(
                CONVERSATION_ID, rejectCard, "cmd-reject", 1L, 1L, ToolCallAction.REJECT, "先不改", Map.of(), null));
        engine.decide(reject, contract);

        Map<String, Object> rejectAttrs = rejectExec.getAgentRequest().runtimeParametersOrDefault().getAttributes();
        assertTrue(ExecutionAttributes.isPlanMode(rejectAttrs));
        assertEquals(AgentPermissionMode.READ_ONLY_REVIEW, AgentPermissionMode.from(rejectAttrs));
        assertEquals(WorkspaceAccessMode.READ_ONLY, rejectExec.getAgentRequest().getWorkspaceOptions().getAccessMode());
    }

    @Test
    void realReadOnlyAgentKeepsReadOnlyAfterApprovalAndAppendsReminder() {
        stubAgentMode(AgentPermissionMode.READ_ONLY_REVIEW);
        ToolCall card = planCardWithDecisions();
        Execution execution = planExecution(true);

        SlotDecisionCommand approve = commandFactory.assemble(new DecisionSubmission(
                CONVERSATION_ID, card, "cmd-ro", 1L, 1L, ToolCallAction.APPROVE, "",
                Map.of("d1", "方案 A", "d2", "否"), null));
        SlotResolutionItem item = strategy.prepareSlotResolutions(
                execution, List.of(card), approve, contract).getFirst();
        assertTrue(item.outputText().contains("仍为「只读访问」"));

        reloader.reloadIfNeeded(execution, com.summit.lx.toolcall.domain.model.ToolCallKind.PLAN,
                ToolCallAction.APPROVE, CONVERSATION_ID);
        Map<String, Object> attrs = execution.getAgentRequest().runtimeParametersOrDefault().getAttributes();
        assertFalse(attrs.containsKey(ExecutionAttributes.PLAN_MODE));
        assertEquals(AgentPermissionMode.READ_ONLY_REVIEW, AgentPermissionMode.from(attrs));
        assertEquals(WorkspaceAccessMode.READ_ONLY, execution.getAgentRequest().getWorkspaceOptions().getAccessMode());
        assertTrue(execution.getAgentRequest().getToolSpec().getForbiddenTools().contains(ToolCatalog.CREATE_PLAN),
                "解除 /plan 临时例外后，真实只读档重新禁用 create_plan");
    }

    private void stubAgentMode(AgentPermissionMode mode) {
        AgentVO agent = new AgentVO();
        agent.setId(AGENT_ID);
        agent.setPermissionMode(mode.name());
        when(agentService.findById(AGENT_ID)).thenReturn(Result.success(agent));
    }

    private ToolCall planCardWithDecisions() {
        String content = converter.planContent(new ToolCallConverter.PlanContent(
                "实现计划", "摘要", "## 正文",
                List.of(
                        new ToolCallConverter.PlanDecision("d1", "选用哪种存储？", List.of("方案 A", "方案 B")),
                        new ToolCallConverter.PlanDecision("d2", "是否保留旧接口？", List.of("是", "否")))));
        return ToolCall.builder().id("call-plan").conversationId(CONVERSATION_ID).executionId(EXECUTION_ID)
                .toolName(ToolCatalog.CREATE_PLAN).type(ToolCallType.PROMISE).status(ToolCallStatus.PENDING)
                .content(content).rawInput("{\"args\":{}}")
                .createdAt(Instant.now()).updatedAt(Instant.now()).build();
    }

    private Execution planExecution(boolean planMode) {
        ToolSpec spec = toolListProcessor.processSpec(ToolCatalog.DEFAULT_AGENT_TOOLS, ToolProcessingContext.builder()
                .permissionMode(AgentPermissionMode.READ_ONLY_REVIEW)
                .plan(planMode)
                .deferRareTools(true)
                .projectMemory(true)
                .build());
        Map<String, Object> attrs = new LinkedHashMap<>();
        attrs.put(ExecutionAttributes.SESSION_ID, String.valueOf(CONVERSATION_ID));
        attrs.put(AgentPermissionMode.ATTRIBUTE_KEY, AgentPermissionMode.READ_ONLY_REVIEW.name());
        if (planMode) {
            attrs.put(ExecutionAttributes.PLAN_MODE, Boolean.TRUE);
        }
        AgentRequest request = AgentRequest.builder()
                .toolSpec(spec)
                .workspaceOptions(AgentPermissionMode.READ_ONLY_REVIEW.workspaceOptions())
                .runtimeParameters(AgentRuntimeParameters.builder().attributes(attrs).build())
                .build();
        return Execution.builder()
                .id(String.valueOf(EXECUTION_ID))
                .executionState(ExecutionState.SUSPENDED)
                .agentRequest(request)
                .messages(new ArrayList<>(List.of(ToolMessageEntity.builder()
                        .id("call-plan").name(ToolCatalog.CREATE_PLAN).toolOutput("pending").build())))
                .build();
    }
}
