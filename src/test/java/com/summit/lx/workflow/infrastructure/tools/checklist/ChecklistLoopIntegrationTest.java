package com.summit.lx.workflow.infrastructure.tools.checklist;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.agent.AgentRequest;
import com.summit.core.agent.AgentRuntimeParameters;
import com.summit.core.agent.Execution;
import com.summit.core.agent.ExecutionState;
import com.summit.core.compact.ContextAttachmentProvider;
import com.summit.core.conversation.api.ChatResponseEntity;
import com.summit.core.conversation.api.ToolCallRequest;
import com.summit.core.conversation.event.ContextEventPublisher;
import com.summit.core.conversation.event.RuntimeEventPublisher;
import com.summit.core.conversation.message.AiMessageEntity;
import com.summit.core.conversation.message.TokenUsageEntity;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.core.exception.MaxStepsExceededException;
import com.summit.core.model.chat.ChatModel;
import com.summit.core.runtime.loop.*;
import com.summit.core.tool.*;
import com.summit.lx.checklist.application.ChecklistCommand;
import com.summit.lx.checklist.application.ChecklistService;
import com.summit.lx.checklist.application.ChecklistVO;
import com.summit.lx.checklist.application.ReminderDecision;
import com.summit.lx.checklist.domain.model.ChecklistStatus;
import com.summit.lx.checklist.support.ChecklistTestDatabase;
import com.summit.lx.execution.ExecutionAttributes;
import com.summit.lx.execution.infrastructure.repository.ExecutionRepositoryImpl;
import com.summit.lx.session.domain.repo.SessionRepository;
import com.summit.lx.tools.application.port.ToolCatalog;
import com.summit.lx.workflow.application.input.InputResolver;
import com.summit.lx.workflow.application.input.MailInputChannel;
import com.summit.lx.workflow.application.input.SubExecutionResultChannel;
import com.summit.lx.workflow.application.lifecycle.SubExecutionDependency;
import com.summit.lx.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import com.summit.lx.workflow.infrastructure.tools.config.AnnotatedToolTestDefinitions;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.delegation.SubAgentWaitInterceptor;
import com.summit.runtime.context.RuntimeContext;
import com.summit.runtime.conversation.DefaultConversationManager;
import com.summit.runtime.conversation.DefaultTokenizer;
import com.summit.runtime.loop.AgentLoopStepRunner;
import com.summit.runtime.loop.ContextUsageReporter;
import com.summit.runtime.loop.DefaultLoopInterceptor;
import com.summit.runtime.loop.DefaultLoopInterceptorProcessor;
import com.summit.runtime.model.invoker.DefaultChatModelInvoker;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ChecklistLoopIntegrationTest {
    private static final long SESSION = 6401L;
    private ChecklistTestDatabase fixture;
    private ChecklistService service;
    private ChecklistVO created;
    private final AtomicInteger calls = new AtomicInteger();
    private final AtomicInteger transcripts = new AtomicInteger();

    @BeforeEach
    void start() {
        fixture = ChecklistTestDatabase.start("checklist-loop");
        service = fixture.service();
        created = service.create(ChecklistCommand.create(SESSION, null, "执行", List.of("一步")));
    }

    @AfterEach
    void close() { fixture.close(); }

    @Test
    void aReminderActuallyCallsTheModelAgainAndThenClosesWithoutProgress() throws Exception {
        Execution execution = execution();
        LoopResult result = runner(command -> {
            int round = calls.incrementAndGet();
            if (round == 2) assertTrue(command.getMessages().stream()
                    .anyMatch(message -> message.text().contains("[lingxi-checklist-reminder:")));
            return response(List.of());
        }, List.of(reminder(new ChecklistReminderDelivery(mock(ExecutionRepository.class)))), 2).run(execution, signal());

        assertEquals(LoopResult.Status.COMPLETED, result.status());
        assertEquals(2, calls.get());
        assertEquals(2, transcripts.get());
        assertEquals(6, execution.getTokenUsage().getTotalTokens());
        assertEquals(ChecklistStatus.UNFINISHED, fixture.repository()
                .findByIdWithSteps(created.getChecklistId()).orElseThrow().getStatus());
    }

    @Test
    void theNextRoundCanUseTheActualUpdateExecutorAndCompleteNormally() throws Exception {
        Execution execution = execution();
        String args = "{\"checklistId\":" + created.getChecklistId() + ",\"stepId\":"
                + created.getSteps().getFirst().getStepId() + ",\"status\":\"COMPLETED\"}";
        LoopResult result = runner(command -> {
            int round = calls.incrementAndGet();
            return response(round == 2 ? List.of(new ToolCallRequest("update", ToolCatalog.UPDATE_CHECKLIST_STEP, 0, args)) : List.of());
        }, List.of(reminder(new ChecklistReminderDelivery(mock(ExecutionRepository.class)))), 3).run(execution, signal());

        assertEquals(LoopResult.Status.COMPLETED, result.status());
        assertEquals(3, calls.get());
        assertEquals(3, transcripts.get());
        assertEquals("COMPLETED", fixture.repository().findByIdWithSteps(created.getChecklistId())
                .orElseThrow().getStatus().name());
        assertEquals(1L, fixture.repository().findByIdWithSteps(created.getChecklistId()).orElseThrow().getProgressVersion());
    }

    @Test
    void completingAndStartingNextStepUseOneToolCallInTheRealLoop() throws Exception {
        ChecklistVO checklist = service.modify(ChecklistCommand.modify(SESSION, created.getChecklistId(), null,
                null, List.of("下一步"), null, null));
        ObjectMapper objectMapper = new ObjectMapper();
        String firstArgs = objectMapper.writeValueAsString(Map.of("checklistId", checklist.getChecklistId(),
                "stepId", checklist.getSteps().getFirst().getStepId(), "status", "COMPLETED", "continueNextStep", true));
        String secondArgs = objectMapper.writeValueAsString(Map.of("checklistId", checklist.getChecklistId(),
                "stepId", checklist.getSteps().get(1).getStepId(), "status", "COMPLETED"));
        LoopResult result = runner(command -> {
            int round = calls.incrementAndGet();
            if (round == 1) {
                return response(List.of(new ToolCallRequest("first", ToolCatalog.UPDATE_CHECKLIST_STEP, 0, firstArgs)));
            }
            if (round == 2) {
                ChecklistVO current = service.findCurrent(SESSION).orElseThrow();
                assertEquals(List.of("COMPLETED", "IN_PROGRESS"), current.getSteps().stream()
                        .map(ChecklistVO.StepVO::getStatus).toList());
                return response(List.of(new ToolCallRequest("second", ToolCatalog.UPDATE_CHECKLIST_STEP, 0, secondArgs)));
            }
            return response(List.of());
        }, List.of(reminder(new ChecklistReminderDelivery(mock(ExecutionRepository.class)))), 3).run(execution(), signal());

        assertEquals(LoopResult.Status.COMPLETED, result.status());
        assertEquals(3, calls.get());
        assertEquals(3, transcripts.get());
        ChecklistVO finished = service.findCurrent(SESSION).orElseThrow();
        assertEquals("COMPLETED", finished.getStatus());
        assertEquals(2L, finished.getProgressVersion());
    }

    @Test
    void dependencySuspensionHappensBeforeReminderConsumption() throws Exception {
        MailInputChannel mail = mock(MailInputChannel.class);
        when(mail.peekPendingItems(any())).thenReturn(List.of());
        SessionExecutionRegistry registry = mock(SessionExecutionRegistry.class);
        when(registry.hasUnfinishedChildren(SESSION)).thenReturn(true);
        InputResolver inputs = new InputResolver(mail,
                new SubExecutionResultChannel(new SubExecutionDependency(registry,
                        mock(SessionRepository.class), mock(ExecutionRepositoryImpl.class))),
                new ObjectMapper().findAndRegisterModules());
        LoopResult result = runner(command -> { calls.incrementAndGet(); return response(List.of()); },
                List.of(reminder(new ChecklistReminderDelivery(mock(ExecutionRepository.class))),
                        new SubAgentWaitInterceptor(inputs)), 3).run(execution(), signal());

        assertEquals(LoopResult.Status.SUSPENDED, result.status());
        assertEquals(1, calls.get());
        assertFalse(fixture.repository().findByIdWithSteps(created.getChecklistId()).orElseThrow().isRemindStatus());
    }

    @Test
    void cancellationDuringDeliveryWinsOverContinuation() throws Exception {
        ChecklistReminderDelivery cancelling = new ChecklistReminderDelivery(mock(ExecutionRepository.class)) {
            public void append(LoopContext context, ReminderDecision decision) {
                super.append(context, decision);
                context.getSignal().requireSuspend();
                context.getSignal().requireCancel();
            }
        };
        LoopResult result = runner(command -> { calls.incrementAndGet(); return response(List.of()); },
                List.of(reminder(cancelling)), 2).run(execution(), signal());

        assertEquals(LoopResult.Status.CANCELLED, result.status());
        assertEquals(1, calls.get());
        assertEquals(ChecklistStatus.ACTIVE, fixture.repository()
                .findByIdWithSteps(created.getChecklistId()).orElseThrow().getStatus());
    }

    @Test
    void aReminderCannotInventAnExtraModelBudget() {
        assertThrows(MaxStepsExceededException.class, () -> runner(command -> {
            calls.incrementAndGet();
            return response(List.of());
        }, List.of(reminder(new ChecklistReminderDelivery(mock(ExecutionRepository.class)))), 1).run(execution(), signal()));

        assertEquals(1, calls.get());
        assertEquals(ChecklistStatus.ACTIVE, fixture.repository()
                .findByIdWithSteps(created.getChecklistId()).orElseThrow().getStatus());
    }

    private ChecklistReminderInterceptor reminder(ChecklistReminderDelivery delivery) {
        return new ChecklistReminderInterceptor(service, delivery);
    }

    private AgentLoopStepRunner runner(ChatModel model, List<LoopInterceptor> business, int maxAttempts) {
        UpdateChecklistStepTool executor = new UpdateChecklistStepTool(new ObjectMapper().findAndRegisterModules(), service);
        ToolDefinition<?> definition = AnnotatedToolTestDefinitions.create(UpdateChecklistStepTool.class, executor);
        ToolExecutionManager tools = new ToolExecutionManager() {
            public List<ToolExecuteResult> execute(ToolExecuteCommand command) {
                List<ToolExecuteResult> results = new ArrayList<>();
                for (ToolCallRequest request : command.requests()) {
                    ToolExecuteResult result = executor.execute(ToolExecution.builder().id(request.id())
                            .executionId(command.executionId()).args(request.arguments()).attributes(command.attributes()).build());
                    assertTrue(result.isSuccess(), result.getToolOutput());
                    result.setId(request.id());
                    result.setRequestIndex(request.requestIndex());
                    result.setToolSpecification(definition);
                    results.add(result);
                }
                return results;
            }
            public ToolRegistry toolRegistry() { return new ToolRegistry(List.of(definition)); }
        };
        RuntimeBoundaryChecker boundary = new RuntimeBoundaryChecker() {
            public void checkModelAttempt(Execution execution) {
                if (execution.getModelAttempts() >= maxAttempts) throw new MaxStepsExceededException("测试预算耗尽");
            }
            public CheckPointResult before(TokenUsageEntity usage, Execution execution) {
                checkModelAttempt(execution);
                return CheckPointResult.continueWith();
            }
            public CheckPointResult after(TokenUsageEntity usage, Execution execution) { return CheckPointResult.continueWith(); }
        };
        List<LoopInterceptor> interceptors = new ArrayList<>(business);
        interceptors.add(new DefaultLoopInterceptor());
        // 框架升级：runner 每轮都要用 ContextUsageReporter 算上下文基线（之前由 BoundaryChecker 内部兜底），
        // 未注入 reporter 时 runner 会拿到 tokenizer 为 null 的实例并 NPE，故这里显式给一个。
        RuntimeEventPublisher events = new RuntimeEventPublisher(List.of());
        ContextUsageReporter usage = new ContextUsageReporter(new DefaultTokenizer(), new ContextEventPublisher(List.of()), 1);
        return new AgentLoopStepRunner(RuntimeContext.builder()
                .conversationManager(DefaultConversationManager.builder()
                        .conversationTranscriptSink((id, ai, results, responseId, metadata) -> transcripts.incrementAndGet())
                        .contextAttachmentProvider(ContextAttachmentProvider.NONE)
                        .build())
                .runtimeBoundaryChecker(boundary).toolExecutionManager(tools)
                .runtimeEventPublisher(events).usage(usage)
                .loopInterceptorProcessor(new DefaultLoopInterceptorProcessor(interceptors))
                .invoker(new DefaultChatModelInvoker(model)).build());
    }

    private Execution execution() {
        return Execution.builder().id("1001").executionState(ExecutionState.RUNNING)
                .messages(new ArrayList<>(List.of(UserMessageEntity.from("执行任务"))))
                .tokenUsage(TokenUsageEntity.empty()).agentRequest(AgentRequest.builder()
                        .toolSpec(com.summit.core.agent.ToolSpec.builder().toolList(List.of(ToolCatalog.UPDATE_CHECKLIST_STEP)).build())
                        .runtimeParameters(AgentRuntimeParameters.builder()
                                .attributes(Map.of(ExecutionAttributes.SESSION_ID, String.valueOf(SESSION))).build())
                        .build()).build();
    }

    private ExecutionControlSignal signal() { return new ExecutionControlSignal("1001"); }

    private ChatResponseEntity response(List<ToolCallRequest> calls) {
        return ChatResponseEntity.builder().aiMessageEntity(AiMessageEntity.builder().text("执行结果").toolCalls(calls).build())
                .tokenUsage(TokenUsageEntity.of(3, 2, 1)).build();
    }
}
