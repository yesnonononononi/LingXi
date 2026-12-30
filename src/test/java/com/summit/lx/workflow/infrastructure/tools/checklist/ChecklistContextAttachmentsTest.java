package com.summit.lx.workflow.infrastructure.tools.checklist;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.agent.AgentRequest;
import com.summit.core.agent.AgentRuntimeParameters;
import com.summit.core.agent.Execution;
import com.summit.core.compact.ContextAttachmentProvider;
import com.summit.core.compact.ContextCompactRequest;
import com.summit.core.conf.ModelRetryConfig;
import com.summit.core.conf.TextModelConfig;
import com.summit.core.conversation.CheckpointSaver;
import com.summit.core.conversation.api.ChatRequestEntity;
import com.summit.core.conversation.api.ChatResponseEntity;
import com.summit.core.conversation.event.ContextEventPublisher;
import com.summit.core.conversation.message.AiMessageEntity;
import com.summit.core.conversation.message.SystemMessageEntity;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.core.model.ModelProtocol;
import com.summit.core.model.ModelProvider;
import com.summit.core.model.chat.ChatModel;
import com.summit.core.runtime.loop.*;
import com.summit.runtime.compact.RequestCompactModelResolver;
import com.summit.runtime.model.DefaultModelGateway;
import com.summit.lx.checklist.application.*;
import com.summit.lx.checklist.support.ChecklistTestDatabase;
import com.summit.lx.execution.ExecutionAttributes;
import com.summit.lx.toolcall.application.convert.ToolCallConverter;
import com.summit.lx.toolcall.domain.model.ToolCall;
import com.summit.lx.toolcall.domain.model.ToolCallType;
import com.summit.lx.toolcall.domain.repo.ToolCallRepository;
import com.summit.lx.tools.application.port.ToolCatalog;
import com.summit.lx.workflow.infrastructure.tools.plan.PlanContextAttachmentProvider;
import com.summit.runtime.compact.DefaultCompactSummaryApplier;
import com.summit.runtime.compact.DefaultContextPruner;
import com.summit.runtime.compact.DefaultModelCompacter;
import com.summit.runtime.conversation.DefaultConversationManager;
import com.summit.runtime.conversation.DefaultTokenizer;
import com.summit.runtime.loop.ContextUsageReporter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class ChecklistContextAttachmentsTest {
    private static final long SESSION = 9401L;
    private ChecklistTestDatabase database;
    private ChecklistService service;
    private ChecklistVO created;
    private ChecklistContextInjector injector;
    private ChecklistReminderDelivery delivery;
    private Execution execution;
    private Execution checkpoint;
    private ContextAttachmentProvider attachments;
    private final ExecutionRepository executions = mock(ExecutionRepository.class);
    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();

    @BeforeEach
    void start() {
        database = ChecklistTestDatabase.start("protected-checklist");
        service = database.service();
        created = service.create(ChecklistCommand.create(SESSION, null, "初始任务", List.of("编译", "验证")));
        injector = new ChecklistContextInjector(service);
        delivery = new ChecklistReminderDelivery(executions);
        execution = Execution.builder().id("1001").agentRequest(AgentRequest.builder()
                .toolSpec(com.summit.core.agent.ToolSpec.builder().toolList(List.of(ToolCatalog.UPDATE_CHECKLIST_STEP)).build())
                .runtimeParameters(AgentRuntimeParameters.builder().attributes(
                        Map.of(ExecutionAttributes.SESSION_ID, String.valueOf(SESSION))).build()).build())
                .messages(new ArrayList<>(List.of(SystemMessageEntity.builder().text("基础系统指令").build(),
                        UserMessageEntity.from("执行任务")))).build();
        doAnswer(invocation -> {
            Execution saved = invocation.getArgument(0);
            checkpoint = json.readValue(json.writeValueAsBytes(saved), Execution.class);
            return null;
        }).when(executions).save(any());
        when(executions.findById(anyString())).thenAnswer(invocation -> Optional.ofNullable(checkpoint));
        ChecklistContextAttachmentProvider checklist = new ChecklistContextAttachmentProvider(service, executions);
        ToolCallRepository plans = mock(ToolCallRepository.class);
        ToolCallConverter converter = new ToolCallConverter(json);
        when(plans.listByExecutionId(1001L)).thenReturn(List.of(
                ToolCall.builder().id("old").type(ToolCallType.PROMISE)
                        .content(converter.planContent(new ToolCallConverter.PlanContent("旧计划", null, "旧计划正文", List.of()))).build(),
                ToolCall.builder().id("new").type(ToolCallType.PROMISE)
                        .content(converter.planContent(new ToolCallConverter.PlanContent("当前计划", null, "计划正文", List.of()))).build()));
        PlanContextAttachmentProvider plan = new PlanContextAttachmentProvider(plans, converter);
        attachments = ContextAttachmentProvider.compose(List.of(checklist, plan));
    }

    @AfterEach
    void close() { database.close(); }

    @Test
    void reminderPersistsItsReceiptWithoutAnAutomaticRoundCheckpoint() throws Exception {
        saveCheckpoint();
        ReminderDecision decision = service.remindOnNaturalComplete(delivery.buildContext(execution));

        delivery.append(context(), decision);

        verify(executions).save(execution);
        assertNotSame(execution, checkpoint);
        String marker = (String) checkpoint.getAgentRequest().runtimeParametersOrDefault().getAttributes()
                .get(ChecklistReminderState.DELIVERED_MARKER);
        assertNotNull(marker, "投递成功后必须立即保存证据，不能依赖下一轮快照");
        assertTrue(checkpoint.getMessages().stream().anyMatch(message -> message.text().contains(marker)));

        execution.getMessages().removeIf(message -> message.text().contains(marker));
        DefaultConversationManager.builder().contextAttachmentProvider(attachments).build().rebuildContext("工作摘要", execution, CheckpointSaver.NONE);
        assertTrue(execution.getMessages().stream().anyMatch(message -> message.text().contains(marker)));
    }

    @Test
    void reminderCheckpointFailurePropagatesBeforeAnotherModelRound() {
        IllegalStateException failure = new IllegalStateException("保存提醒检查点失败");
        doThrow(failure).when(executions).save(any());
        ChecklistReminderInterceptor reminder = new ChecklistReminderInterceptor(service, delivery);

        assertSame(failure, assertThrows(IllegalStateException.class, () -> reminder.onBeforeComplete(context())));
        assertFalse(reminder.catchErr());
    }

    @Test
    void aRejectedReminderAppendCannotPublishCheckpointEvidence() {
        ReminderDecision decision = service.remindOnNaturalComplete(delivery.buildContext(execution));
        LoopContext rejected = LoopContext.withCompactionCounter(LoopMessages.builder().execution(execution).build(), null, () -> 0, null, messages -> { throw new IllegalStateException("追加提醒失败"); });

        assertThrows(IllegalStateException.class, () -> delivery.append(rejected, decision));
        verify(executions, never()).save(any());
        assertFalse(execution.getAgentRequest().runtimeParametersOrDefault().getAttributes()
                .containsKey(ChecklistReminderState.DELIVERED_MARKER));
    }

    @Test
    void updateNoticesAppendOnlyWhenTheVersionOrTheTitleChangesOrTheMessageIsGone() {
        injector.injectIfNeeded(context(), execution);
        injector.injectIfNeeded(context(), execution);
        assertEquals(3, execution.getMessages().size());
        assertInstanceOf(UserMessageEntity.class, execution.getMessages().getLast(),
                "清单通知按用户消息下发，后续轮次不再改写它");
        assertTrue(execution.getMessages().getLast().text().contains("初始任务"));

        service.modify(ChecklistCommand.modify(SESSION, created.getChecklistId(), "修订任务",
                List.of(new ChecklistCommand.StepContent(created.getSteps().getFirst().getStepId(), "编译全部模块")),
                null, null, null));
        injector.injectIfNeeded(context(), execution);
        assertEquals(0L, service.findActive(SESSION).orElseThrow().getProgressVersion());
        assertEquals(4, execution.getMessages().size(), "标题变了就追加新通知，绝不改写历史那条");
        String text = execution.getMessages().getLast().text();
        assertTrue(text.contains("修订任务"));
        assertTrue(text.contains("stepId " + created.getSteps().getFirst().getStepId()), "通知应带上当前焦点步骤的稳定 stepId");
        assertFalse(text.contains("验证"), "通知只带当前焦点步骤，不倾倒其余步骤正文");

        execution.setMessages(new ArrayList<>(execution.getMessages().subList(0, 2)));
        injector.injectIfNeeded(context(), execution);
        assertEquals(3, execution.getMessages().size(), "消息被压缩带走后必须补回一条");
        assertTrue(execution.getMessages().getLast().text().contains("修订任务"));
        assertEquals(2, execution.getMessages().stream().filter(UserMessageEntity.class::isInstance).count(),
                "补回的是通知，用户原话不动");
    }

    @Test
    void protectedContextRetainsTheEndOfLongStepContent() throws Exception {
        String content = "详细约束".repeat(40) + "尾部约束必须保留";
        service.modify(ChecklistCommand.modify(SESSION, created.getChecklistId(), null,
                List.of(new ChecklistCommand.StepContent(created.getSteps().getFirst().getStepId(), content)),
                null, null, null));
        injector.injectIfNeeded(context(), execution);
        assertFalse(execution.getMessages().getLast().text().contains(content),
                "长正文不进每轮通知，否则同一份快照会被反复计费");
        saveCheckpoint();
        assertTrue(attachments.attachment("1001").orElseThrow().contains(content));
    }

    @Test
    void failedAppendDoesNotPreventTheNextAttemptFromRestoringTheNotice() {
        LoopContext rejected = LoopContext.withCompactionCounter(LoopMessages.builder().execution(execution).build(), null, () -> 0, null, messages -> { throw new IllegalStateException("追加失败"); });
        assertThrows(IllegalStateException.class, () -> injector.injectIfNeeded(rejected, execution));
        injector.injectIfNeeded(context(), execution);
        assertInstanceOf(UserMessageEntity.class, execution.getMessages().getLast());
        assertTrue(execution.getMessages().getLast().text().contains("初始任务"));
    }

    /**
     * 现场：恢复长会话时 messages 里混着只发工具调用的助手消息，{@code text()} 为 null。
     *
     * <p>旧实现把 null 直接丢给 {@code contains}，在提醒注入处抛 NPE，整轮连同已恢复的消息一起作废。</p>
     */
    @Test
    void receiptScanToleratesAssistantMessagesWithoutText() {
        String marker = ChecklistReminderContext.buildDeliveryMarker(
                created.getChecklistId(), created.getProgressVersion(), 1001L);
        execution.getMessages().add(AiMessageEntity.builder().build());
        putDeliveredMarker(marker);

        ChecklistReminderContext receipt = assertDoesNotThrow(() -> ChecklistReminderState.context(execution),
                "没有正文的助手消息不能把证据扫描打断");
        assertFalse(receipt.wasDelivered(created.getChecklistId(), created.getProgressVersion()),
                "找不到提醒正文就只能算未投递，不能凭属性判定已送达");

        assertDoesNotThrow(() -> ChecklistReminderState.appendIfMissing(
                context(), execution, service.findActive(SESSION).orElseThrow()));
    }

    @Test
    void receiptScanStillFindsTheReminderBesideAssistantMessagesWithoutText() {
        String marker = ChecklistReminderContext.buildDeliveryMarker(
                created.getChecklistId(), created.getProgressVersion(), 1001L);
        execution.getMessages().add(AiMessageEntity.builder().build());
        execution.getMessages().add(UserMessageEntity.from("提醒正文\n" + marker));
        putDeliveredMarker(marker);

        ChecklistReminderContext receipt = ChecklistReminderState.context(execution);
        assertTrue(receipt.wasDelivered(created.getChecklistId(), created.getProgressVersion()),
                "容忍 null 不等于从此永远判未投递");
    }

    /** 把投递证据写进运行时属性（与 {@link ChecklistReminderState#appendIfMissing} 同一处真源）。 */
    private void putDeliveredMarker(String marker) {
        AgentRuntimeParameters parameters = execution.getAgentRequest().runtimeParametersOrDefault();
        parameters.setAttributes(Map.of(ExecutionAttributes.SESSION_ID, String.valueOf(SESSION),
                ChecklistReminderState.DELIVERED_MARKER, marker));
    }

    @Test
    void actualPlanAndChecklistProvidersReadFreshStateAndKeepReceiptAcrossPruneAndSummary() throws Exception {
        injector.injectIfNeeded(context(), execution);
        ChecklistReminderInterceptor reminder = new ChecklistReminderInterceptor(service, delivery);
        assertTrue(reminder.onBeforeComplete(context()).loopResult().shouldContinue());
        assertInstanceOf(UserMessageEntity.class, execution.getMessages().getLast(),
                "收尾提醒也按用户消息追加，压缩会保留它");
        saveCheckpoint();
        String attachment = attachments.attachment("1001").orElseThrow();
        assertTrue(attachment.startsWith("# 当前计划\n计划正文"));
        assertFalse(attachment.contains("旧计划正文"));
        assertTrue(attachment.contains("Handle each item honestly"));

        DefaultConversationManager conversations = DefaultConversationManager.builder().contextAttachmentProvider(attachments).build();
        DefaultTokenizer tokenizer = new DefaultTokenizer();
        ContextUsageReporter usage = new ContextUsageReporter(tokenizer, new ContextEventPublisher(List.of()), 1);
        DefaultContextPruner pruner = new DefaultContextPruner(usage, attachments);
        AtomicReference<ChatRequestEntity> compactRequest = new AtomicReference<>();
        ChatModel summaryModel = request -> {
            compactRequest.set(request);
            return ChatResponseEntity.builder().aiMessageEntity(AiMessageEntity.builder().text("工作摘要").build()).build();
        };
        TextModelConfig summaryConfig = TextModelConfig.builder().protocol(ModelProtocol.OPENAI)
                .modelName("summary").build();
        DefaultModelCompacter compacter = DefaultModelCompacter.builder()
                .compactionModels(request -> new RequestCompactModelResolver.CompactionModel(summaryConfig,
                        ModelRetryConfig.builder().enabled(false).build()))
                .modelGateway(DefaultModelGateway.withBuiltInBindings(List.of(new ModelProvider<TextModelConfig, ChatModel>() {
                    public ModelProtocol protocol() { return ModelProtocol.OPENAI; }
                    public Class<TextModelConfig> configType() { return TextModelConfig.class; }
                    public Class<ChatModel> modelType() { return ChatModel.class; }
                    public ChatModel create(TextModelConfig config) { return summaryModel; }
                })))
                .conversationManager(conversations)
                .contextAttachmentProvider(attachments)
                .usage(usage)
                .summaryApplier(new DefaultCompactSummaryApplier(conversations, CheckpointSaver.NONE))
                .build();
        for (int round = 0; round < 3; round++) {
            service.modify(ChecklistCommand.modify(SESSION, created.getChecklistId(), "更新任务" + round,
                    null, null, null, null));
            assertEquals(0L, service.findActive(SESSION).orElseThrow().getProgressVersion());
            assertTrue(attachments.attachment("1001").orElseThrow().contains("更新任务" + round));
            pruner.compact(new ContextCompactRequest(execution));
            injector.injectIfNeeded(context(), execution);
            assertLatestNoticeBounded("更新任务" + round);
            saveCheckpoint();
            assertTrue(compacter.compact(new ContextCompactRequest(execution)));
            String input = compactRequest.get().getMessages().getLast().text();
            assertTrue(input.contains("[PROTECTED APPLICATION STATE]\n# 当前计划"));
            injector.injectIfNeeded(context(), execution);
            assertLatestNoticeBounded("更新任务" + round);
            assertTrue(delivery.buildContext(execution).wasDelivered(created.getChecklistId(), 0L));
            saveCheckpoint();
        }
        assertTrue(reminder.onBeforeComplete(context()).next());
        assertEquals("UNFINISHED", service.findCurrent(SESSION).orElseThrow().getStatus());
    }

    @Test
    void missingMessagesCannotTurnAClaimedQuotaIntoProtectedDeliveryEvidence() throws Exception {
        ChecklistReminderInterceptor reminder = new ChecklistReminderInterceptor(service, delivery);
        reminder.onBeforeComplete(context());
        assertTrue(delivery.buildContext(execution).wasDelivered(created.getChecklistId(), 0L));
        execution.setMessages(new ArrayList<>());
        saveCheckpoint();
        String state = attachments.attachment("1001").orElseThrow();
        assertTrue(state.contains("初始任务"));
        assertFalse(state.contains("lingxi-checklist-reminder:"));
        assertFalse(delivery.buildContext(execution).wasDelivered(created.getChecklistId(), 0L));
    }

    @Test
    void removedChecklistsStopAppendingWithoutRewritingWhatWasAlreadySent() throws Exception {
        injector.injectIfNeeded(context(), execution);
        saveCheckpoint();
        DefaultConversationManager.builder().contextAttachmentProvider(attachments).build().rebuildContext("工作摘要", execution, CheckpointSaver.NONE);
        injector.injectIfNeeded(context(), execution);
        String notice = ChecklistReminderText.renderUpdate(service.findActive(SESSION).orElseThrow());
        assertTrue(execution.getMessages().stream().anyMatch(message -> message.text().equals(notice)));
        int before = execution.getMessages().size();
        service.delete(ChecklistCommand.delete(SESSION, created.getChecklistId()));
        injector.injectIfNeeded(context(), execution);
        assertEquals(before, execution.getMessages().size(), "清单删除不再新增通知，历史消息原样保留");
        assertTrue(execution.getMessages().stream().anyMatch(message -> message.text().contains("计划正文")));
        assertEquals("# 当前计划\n计划正文", attachments.attachment("1001").orElseThrow());
    }

    @Test
    void checklistUserMessagesCarryCompactionMarkerAndDoNotPileUpAcrossCompactions() throws Exception {
        injector.injectIfNeeded(context(), execution);
        UserMessageEntity firstNotice = assertInstanceOf(UserMessageEntity.class, execution.getMessages().getLast());
        assertTrue(firstNotice.hasCompactionMarker(), "清单通知必须带压缩标记，避免被当成真实用户发言");

        ChecklistReminderInterceptor reminder = new ChecklistReminderInterceptor(service, delivery);
        assertTrue(reminder.onBeforeComplete(context()).loopResult().shouldContinue());
        UserMessageEntity reminderMessage = assertInstanceOf(UserMessageEntity.class, execution.getMessages().getLast());
        assertTrue(reminderMessage.hasCompactionMarker(), "收尾提醒必须带压缩标记");

        execution.getMessages().add(AiMessageEntity.builder().text("收到，继续推进").build());
        execution.getMessages().add(UserMessageEntity.from("下一轮用户提问"));
        saveCheckpoint();

        DefaultConversationManager conversations = DefaultConversationManager.builder().contextAttachmentProvider(attachments).build();
        conversations.rebuildContext("第一次摘要", execution, CheckpointSaver.NONE);
        assertFalse(execution.getMessages().stream().anyMatch(message -> message.text().equals(firstNotice.text())),
                "已答复的旧清单通知不再作为用户发言重放，避免历史轮次被当成未答复提问");
        assertTrue(execution.getMessages().stream().filter(SystemMessageEntity.class::isInstance)
                        .anyMatch(message -> message.text().contains("计划正文")),
                "压缩后清单与计划状态必须仍由受保护附件承载，不能随旧通知一起消失");

        execution.getMessages().add(AiMessageEntity.builder().text("继续处理").build());
        execution.getMessages().add(UserMessageEntity.from("再下一轮用户提问"));
        conversations.rebuildContext("第二次摘要", execution, CheckpointSaver.NONE);
        assertFalse(execution.getMessages().stream().anyMatch(message -> message.text().equals(firstNotice.text())),
                "已有后续回复且经过两次压缩的旧清单通知必须淘汰，不能永久堆叠在 earlierUsers");
    }

    /** 通知只保留最近一份，且不复制步骤正文：每轮追加正文会把同一份快照反复计费。 */
    private void assertLatestNoticeBounded(String title) {
        String current = ChecklistReminderText.renderUpdate(service.findActive(SESSION).orElseThrow());
        assertTrue(current.contains(title));
        assertEquals(1, execution.getMessages().stream().filter(UserMessageEntity.class::isInstance)
                .filter(message -> message.text().equals(current)).count(), "同一版本的通知只留一条");
        assertTrue(execution.getMessages().size() <= 12, execution.getMessages().toString());
    }

    private void saveCheckpoint() throws Exception {
        checkpoint = json.readValue(json.writeValueAsBytes(execution), Execution.class);
    }

    private LoopContext context() {
        return LoopContext.withCompactionCounter(LoopMessages.builder().execution(execution).build(), new ExecutionControlSignal(execution.getId()), () -> 0, null, messages -> execution.getMessages().addAll(messages));
    }
}
