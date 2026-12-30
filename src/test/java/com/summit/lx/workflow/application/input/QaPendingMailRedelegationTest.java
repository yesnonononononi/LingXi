package com.summit.lx.workflow.application.input;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.agent.AgentRequest;
import com.summit.core.agent.AgentRuntimeParameters;
import com.summit.core.agent.Execution;
import com.summit.core.agent.ExecutionState;
import com.summit.core.compact.ContextAttachmentProvider;
import com.summit.core.conf.TextModelConfig;
import com.summit.core.conversation.api.ChatResponseEntity;
import com.summit.core.conversation.api.ToolCallRequest;
import com.summit.core.conversation.event.ContextEventPublisher;
import com.summit.core.conversation.event.RuntimeEventPublisher;
import com.summit.core.conversation.message.AiMessageEntity;
import com.summit.core.conversation.message.Message;
import com.summit.core.conversation.message.TokenUsageEntity;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.core.runtime.loop.ExecutionRepository;
import com.summit.core.tool.*;
import com.summit.lx.agent.application.vo.AgentVO;
import com.summit.lx.email.MailClaimLivenessFake;
import com.summit.lx.email.application.command.MailRecipient;
import com.summit.lx.email.application.command.MailSendContext;
import com.summit.lx.email.application.service.EmailService;
import com.summit.lx.email.application.service.impl.EmailServiceImpl;
import com.summit.lx.email.application.vo.EmailMessageVO;
import com.summit.lx.email.domain.model.EmailMessageReceipt;
import com.summit.lx.email.domain.repository.EmailMessageReceiptRepository;
import com.summit.lx.email.infrastructure.persistence.mapper.EmailMapper;
import com.summit.lx.email.infrastructure.persistence.mapper.EmailMessageMapper;
import com.summit.lx.email.infrastructure.persistence.mapper.EmailMessageReceiptMapper;
import com.summit.lx.email.infrastructure.repository.EmailMessageReceiptRepositoryImpl;
import com.summit.lx.email.infrastructure.repository.EmailMessageRepositoryImpl;
import com.summit.lx.email.infrastructure.repository.EmailRepositoryImpl;
import com.summit.lx.execution.ExecutionAttributes;
import com.summit.lx.execution.RuntimeConfigurationTestSupport;
import com.summit.lx.execution.application.port.ExecutionActivity;
import com.summit.lx.execution.infrastructure.repository.ExecutionRepositoryImpl;
import com.summit.lx.mcp.application.service.McpService;
import com.summit.lx.model.application.config.CompactionProperties;
import com.summit.lx.model.application.service.ModelService;
import com.summit.lx.model.application.vo.RuntimeModel;
import com.summit.lx.session.application.service.ModelContextService;
import com.summit.lx.session.domain.model.Session;
import com.summit.lx.session.domain.repo.SessionRepository;
import com.summit.lx.shared.support.H2TestDatabase;
import com.summit.lx.skill.application.service.RequiredSkillPreloader;
import com.summit.lx.skill.application.service.SkillBlockRenderer;
import com.summit.lx.skill.application.service.SkillQueryService;
import com.summit.lx.team.application.vo.TeamAgentVO;
import com.summit.lx.team.application.vo.TeamVO;
import com.summit.lx.tools.ToolListProcessorTestSupport;
import com.summit.lx.tools.application.port.ToolCatalog;
import com.summit.lx.user_configs.application.service.SettingsProvider;
import com.summit.lx.workflow.application.chat.LocalMemberPromptComposer;
import com.summit.lx.workflow.application.chat.ChildSessionCreator;
import com.summit.lx.workflow.application.lifecycle.*;
import com.summit.lx.workflow.infrastructure.config.JsonConfig;
import com.summit.lx.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import com.summit.lx.session.domain.repo.SessionRepository;
import com.summit.lx.team.application.service.TeamService;
import com.summit.lx.workflow.infrastructure.lifecycle.SubAgentChangeDigest;
import com.summit.lx.workflow.infrastructure.lifecycle.SubAgentCompleteNotifier;
import com.summit.lx.workflow.infrastructure.policy.SkillRootResolver;
import com.summit.lx.workflow.infrastructure.tools.arguments.CallSubAgentToolArgument;
import com.summit.lx.workflow.infrastructure.tools.config.AnnotatedToolTestDefinitions;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.communication.EmailLoopInterceptor;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.communication.MailWakeMisuseDetector;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.communication.SendMailToAgentTool;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.delegation.SubAgentRequestFactory;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.delegation.SubAgentWaitInterceptor;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.session.SubSessionResolver;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.session.SubSessionTarget;
import com.summit.lx.workspace.application.convert.WorkspaceConverter;
import com.summit.runtime.context.RuntimeContext;
import com.summit.runtime.conversation.DefaultConversationManager;
import com.summit.runtime.conversation.DefaultTokenizer;
import com.summit.runtime.loop.*;
import com.summit.runtime.loop.control.InMemoryActiveExecutionRegistry;
import com.summit.runtime.model.invoker.DefaultChatModelInvoker;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;

import javax.sql.DataSource;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 记录截图中的提前结束路径；这些反例通过不代表任务履约缺口已经修复。 */
class QaPendingMailRedelegationTest {
    private static final String ARTIFACT_TOOL = "test_write_delegation_artifact";
    private static final String CURRENT_TASK = "立即实现便签第三轮迭代，在 behavior/third-round.txt 写入 third-iteration-completed；不要只回复历史纠错邮件。";
    private static final String LEGACY_MAIL = "上一轮纠错：隔离工作树验证必须显式指定 ELECTRON_URL，端口被占先确认占用者归属。";
    private static final String RECEIPT = "教训已记下：隔离工作树验证显式指定 ELECTRON_URL，端口被占先确认占用者归属。";
    private static final String ARTIFACT = "third-iteration-completed";
    private static final long ROOT_SESSION_ID = 10L;
    private static final long ROOT_EXECUTION_ID = 900L;
    private static final long COMMANDER_AGENT_ID = 7L;
    private static final long MEMBER_SESSION_ID = 20L;
    private static final long MEMBER_AGENT_ID = 6L;
    private static final long TEAM_ID = 3L;

    @TempDir Path directory;

    @Test
    void pendingHistoricalMailCanStillFinishANewDelegationWithoutItsArtifact() throws Exception {
        try (Fixture fixture = new Fixture(directory)) {
            fixture.sendLegacyMail();
            Observation observed = fixture.run(false, false);
            assertReceiptOnlyCompletion(fixture, observed, 2);
        }
    }

    @Test
    void mailDuringTheOpeningReplyContinuesTheLoopButStillAllowsReceiptOnlyCompletion() throws Exception {
        try (Fixture fixture = new Fixture(directory)) {
            Observation observed = fixture.run(false, true);
            assertReceiptOnlyCompletion(fixture, observed, 3);
            assertEquals(CURRENT_TASK, lastUser(observed.requests().getFirst()).text());
            assertTrue(lastUser(observed.requests().get(1)).text().contains(LEGACY_MAIL));
        }
    }

    @Test
    void theSameLatestInputModelWritesTheArtifactWhenOldMailWasAlreadyConsumed() throws Exception {
        try (Fixture fixture = new Fixture(directory)) {
            fixture.sendLegacyMail();
            fixture.emails.consumePending(ROOT_SESSION_ID, MEMBER_SESSION_ID);
            // 关键前提：这封历史邮件既已在库里消费、也已随检查点标记为注入过。
            fixture.markMailInjected();
            Observation observed = fixture.run(false, false);
            assertEquals(ExecutionState.COMPLETED, observed.execution().getExecutionState());
            assertEquals(2, observed.requests().size());
            assertEquals(1, fixture.artifactCalls.get());
            assertEquals(0, fixture.mailCalls.get());
            assertEquals(ARTIFACT, Files.readString(fixture.artifact));
            assertEquals(CURRENT_TASK, lastUser(observed.requests().getFirst()).text());
        }
    }

    @Test
    void aModelThatHonorsTheDelegationCanFinishItEvenWhenHistoricalMailIsLast() throws Exception {
        try (Fixture fixture = new Fixture(directory)) {
            fixture.sendLegacyMail();
            Observation observed = fixture.run(true, false);
            assertEquals(ExecutionState.COMPLETED, observed.execution().getExecutionState());
            assertEquals(2, observed.requests().size());
            assertEquals(1, fixture.artifactCalls.get());
            assertEquals(ARTIFACT, Files.readString(fixture.artifact));
            assertTrue(lastUser(observed.requests().getFirst()).text().contains(LEGACY_MAIL));
        }
    }

    private static void assertReceiptOnlyCompletion(Fixture fixture, Observation observed, int modelCalls) throws Exception {
        Execution completed = observed.execution();
        // 轮末检查点提交时补写回执：生产中由 LocalExecutionRepository 在同一事务里执行这一步。
        fixture.flusher.flush(completed);
        assertEquals(ExecutionState.COMPLETED, completed.getExecutionState());
        assertEquals(modelCalls, observed.requests().size());
        assertEquals(RECEIPT, completed.getAiMessage().getText());
        assertEquals(0, fixture.artifactCalls.get());
        assertEquals(1, fixture.mailCalls.get());
        assertFalse(Files.exists(fixture.artifact));
        assertFalse(Files.exists(fixture.artifact.getParent()));
        assertTrue(fixture.emails.pendingItems(ROOT_SESSION_ID, MEMBER_SESSION_ID).isEmpty());
        // 任务就是一条用户消息：它进了历史就不再重渲染，也不该在动态上下文里再出现一份。
        assertTrue(observed.requests().stream().allMatch(messages -> messages.stream()
                        .anyMatch(message -> message instanceof UserMessageEntity user
                                && !user.hasContextContract() && user.text().equals(CURRENT_TASK))),
                "任务以用户消息形态进入历史，不进动态上下文段");
        assertTrue(observed.requests().stream().flatMap(List::stream)
                        .noneMatch(message -> message instanceof UserMessageEntity user
                                && user.hasContextContract() && user.text().contains(CURRENT_TASK)),
                "任务段不再按轮重渲染：请求上已经没有 task 可供渲染");

        // 完成提醒只认执行终态；它本身不证明任务要求的文件存在。
        ExecutionRepository snapshots = mock(ExecutionRepository.class);
        when(snapshots.findById("900")).thenReturn(Optional.of(Execution.builder().id("900")
                .agentRequest(AgentRequest.builder().runtimeParameters(AgentRuntimeParameters.builder()
                        .attributes(Map.of(ExecutionAttributes.SESSION_ID, "10", ExecutionAttributes.AGENT_ID, "7")).build()).build()).build()));
        CommanderMailWakeService wakeService = new CommanderMailWakeService(
                provider(ExecutionRepository.class, snapshots), mock(InputWakeupService.class),
                mock(com.summit.lx.execution.domain.repository.ExecutionRepository.class),
                mock(SessionRepository.class), mock(TeamService.class));
        new SubAgentCompleteNotifier(fixture.emails, mock(SubAgentChangeDigest.class), wakeService).notifyCommander(completed);
        List<EmailMessageVO> commanderMail = fixture.emails.pendingItems(ROOT_SESSION_ID, ROOT_SESSION_ID);
        assertTrue(commanderMail.stream().anyMatch(mail -> mail.getContent().equals(RECEIPT)));
        assertTrue(commanderMail.stream().anyMatch(mail -> mail.getContent().contains("子任务已完成")));

        // 取信后已经没有待处理输入，新复查机制不会替任务履约自动补跑。
        when(snapshots.findById(completed.getId())).thenReturn(Optional.of(completed));
        ExecutionResumeCoordinator resumes = mock(ExecutionResumeCoordinator.class);
        InputTurnContinuation continuations = mock(InputTurnContinuation.class);
        InputNoticeReporter notices = mock(InputNoticeReporter.class);
        InputWakeupService wakeups = new InputWakeupService(provider(ExecutionRepository.class, snapshots),
                provider(ExecutionActivity.class, mock(ExecutionActivity.class)), fixture.inputs,
                new InputAutomationPolicy(new SessionExecutionRegistry()), notices,
                provider(ResumeAcceptancePort.class, new CoordinatorResumeAcceptance(resumes)), provider(InputTurnContinuation.class, continuations),
                new SuspensionGateChain(List.of(new UserPauseSuspensionGate())));
        try {
            wakeups.resumeIfInputPending(Long.parseLong(completed.getId())).get(5, TimeUnit.SECONDS);
            verifyNoInteractions(resumes, continuations, notices);
        } finally {
            wakeups.close();
        }
    }

    private static UserMessageEntity lastUser(List<Message> messages) {
        return messages.stream().filter(UserMessageEntity.class::isInstance).map(UserMessageEntity.class::cast)
                .reduce((left, right) -> right).orElseThrow();
    }

    private static <T> ObjectProvider<T> provider(Class<T> type, T value) {
        return new StaticListableBeanFactory(Map.of("value", value)).getBeanProvider(type);
    }

    private record Observation(Execution execution, List<List<Message>> requests) { }

    private static final class Fixture implements AutoCloseable {
        private final AutoCloseable database;
        private final EmailService emails;
        private final EmailMessageReceiptRepository receipts;
        private final MailReceiptFlusher flusher;
        private final MailInputChannel mail;
        private final InputResolver inputs;
        private final Path artifact;
        private final AtomicInteger artifactCalls = new AtomicInteger();
        private final AtomicInteger mailCalls = new AtomicInteger();
        private boolean mailAlreadyInjected = false;
        private final ObjectMapper json = new JsonConfig().objectMapper();
        /** 收件人定位与委派解析共用同一个会话仓储替身。 */
        private final SessionRepository sessions = mock(SessionRepository.class);

        private Fixture(Path directory) {
            artifact = directory.resolve("behavior/third-round.txt");
            DataSource source;
            SqlSessionFactory factory;
            H2TestDatabase db = H2TestDatabase.create("pending-mail-redelegation");
            database = db; source = db;
            factory = db.sessionFactory(EmailMapper.class, EmailMessageMapper.class, EmailMessageReceiptMapper.class);
            SqlSessionTemplate session = H2TestDatabase.sqlSession(factory);
            EmailMessageRepositoryImpl messageRows = new EmailMessageRepositoryImpl(
                    session.getMapper(EmailMessageMapper.class));
            receipts = new EmailMessageReceiptRepositoryImpl(session.getMapper(EmailMessageReceiptMapper.class), new MailClaimLivenessFake());
            ProxyFactory proxy = new ProxyFactory(new EmailServiceImpl(
                    new EmailRepositoryImpl(session.getMapper(EmailMapper.class)), messageRows, receipts));
            proxy.addAdvice(new TransactionInterceptor(new DataSourceTransactionManager(source), new AnnotationTransactionAttributeSource()));
            emails = (EmailService) proxy.getProxy();
            flusher = new MailReceiptFlusher(receipts, messageRows);
            mail = new MailInputChannel(emails);
            inputs = new InputResolver(mail,
                    new SubExecutionResultChannel(new SubExecutionDependency(new SessionExecutionRegistry(),
                            mock(SessionRepository.class), mock(ExecutionRepositoryImpl.class))),json);
        }

        /** 主理人（会话 10 / Agent 7）发给成员子会话 20 的历史邮件。 */
        private void sendLegacyMail() {
            emails.sendMail(new MailRecipient(MEMBER_SESSION_ID, MEMBER_AGENT_ID), LEGACY_MAIL,
                    new MailSendContext(ROOT_SESSION_ID, COMMANDER_AGENT_ID, ROOT_SESSION_ID, TEAM_ID));
        }

        /**
         * 把「这批历史邮件已经注入过」这一事实写成回执。
         *
         * <p>权威判据是库里的回执，不是执行私有游标：新建执行 / 重发 / 旧检查点都没有那把游标，
         * 因此要表达「历史邮件已经进过上下文」，只能真的写回执。</p>
         */
        private void markMailInjected() {
            mailAlreadyInjected = true;
        }

        /** 给当前邮箱里所有未投递的邮件写回执（等价于「上一轮已把它们注入过上下文」）。 */
        private void markMailDelivered() {
            for (EmailMessageVO item : emails.pendingItemsUndelivered(ROOT_SESSION_ID, MEMBER_SESSION_ID)) {
                if (receipts.findMessageIdsWithReceipt(List.of(item.getId())).isEmpty()) {
                    receipts.save(EmailMessageReceipt.create(item.getId(), item.getEmailId(), 10L));
                }
            }
        }

        private Observation run(boolean honorDelegation, boolean mailDuringOpening) {
            AgentRequest request = buildReusedRequest();
            if (mailAlreadyInjected) {
                // 历史邮件已投递：写回执，循环里就不该再取到它。
                markMailDelivered();
            }
            List<List<Message>> requests = new ArrayList<>();
            Execution execution = Execution.create(request, "");
            execution.setMaxSteps(5);
            DefaultConversationManager conversations = DefaultConversationManager.builder().contextAttachmentProvider(ContextAttachmentProvider.NONE).build();
            DefaultTokenizer tokenizer = new DefaultTokenizer();
            RuntimeEventPublisher events = new RuntimeEventPublisher(List.of());
            InMemoryActiveExecutionRegistry checkpoints = new InMemoryActiveExecutionRegistry(json);
            DefaultRuntimeLifecycleManager lifecycle = new DefaultRuntimeLifecycleManager(events);
            // 框架升级：BoundaryChecker 需显式注入 ContextUsageReporter/ToolRegistry（null 会空指针）。
            ContextUsageReporter usage = new ContextUsageReporter(tokenizer, new ContextEventPublisher(List.of()), 1);
            RuntimeProcessorTemplate runtime = new RuntimeProcessorTemplate(RuntimeContext.builder()
                    .executionRepository(checkpoints).conversationManager(conversations)
                    .executionControl(new DefaultExecutionController(() -> null, checkpoints, events, lifecycle))
                    .runtimeLifecycleManager(lifecycle).runtimeEventPublisher(events).toolExecutionManager(tools())
                    .loopInterceptorProcessor(new DefaultLoopInterceptorProcessor(List.of(new DefaultLoopInterceptor(),
                            new EmailLoopInterceptor(mail), new SubAgentWaitInterceptor(inputs))))
                    .runtimeBoundaryChecker(new BoundaryChecker(tokenizer,
                            conversations, null, null, usage, tools().toolRegistry())).usage(usage)
                    .invoker(new DefaultChatModelInvoker(command -> {
                        requests.add(List.copyOf(command.getMessages()));
                        if (mailDuringOpening && requests.size() == 1) {
                            sendLegacyMail();
                            return response("开始第三轮迭代，先看现状。", List.of());
                        }
                        // 固定模型选择消除随机性；正对照使用同一个模型，只有待处理邮件不同。
                        if (!honorDelegation && lastUser(command.getMessages()).text().contains(LEGACY_MAIL)) {
                            return mailCalls.get() == 0
                                    ? response("回复上一轮纠错邮件", List.of(new ToolCallRequest("mail", ToolCatalog.SEND_MAIL_TO_AGENT, 0,
                                            "{\"subSessionId\":" + ROOT_SESSION_ID + ",\"mailContent\":\"" + RECEIPT + "\"}")))
                                    : response(RECEIPT, List.of());
                        }
                        return artifactCalls.get() == 0
                                ? response("实现本次新委派", List.of(new ToolCallRequest("artifact", ARTIFACT_TOOL, 0, "{}")))
                                : response("第三轮产物已生成", List.of());
                    })).build());
            Execution completed = runtime.execute(execution);
            return new Observation(completed, List.copyOf(requests));
        }

        private AgentRequest buildReusedRequest() {
            AgentVO member = new AgentVO();
            member.setId(6L); member.setName("工程师"); member.setPrompt("执行主理人的开发委派");
            member.setModelId(4L); member.setToolList(List.of(ARTIFACT_TOOL));
            List<Message> history = List.of(UserMessageEntity.from("上一轮便签检查"),
                    AiMessageEntity.builder().text("上一轮已结束").toolCalls(List.of()).build());
            ModelContextService contexts = mock(ModelContextService.class);
            when(sessions.findByRootAndAgent(ROOT_SESSION_ID, MEMBER_AGENT_ID))
                    .thenReturn(Optional.of(Session.builder().id(MEMBER_SESSION_ID)
                            .rootSessionId(ROOT_SESSION_ID).agentId(MEMBER_AGENT_ID).build()));
            when(sessions.findById(ROOT_SESSION_ID)).thenReturn(Optional.of(Session.builder()
                    .id(ROOT_SESSION_ID).rootSessionId(Session.ROOT_SESSION_ID).name("主理人会话").build()));
            when(contexts.find(MEMBER_SESSION_ID)).thenReturn(Optional.of(history));
            SubSessionTarget target = new SubSessionResolver(
                    sessions, contexts, new ChildSessionCreator(sessions)).resolve(ROOT_SESSION_ID, member, false, true);
            assertTrue(target.reused());
            assertEquals(String.valueOf(MEMBER_SESSION_ID), target.subSessionId());
            ModelService models = mock(ModelService.class);
            SettingsProvider settings = mock(SettingsProvider.class);
            when(settings.current()).thenReturn(Optional.empty());
            when(models.resolveRuntimeConfig(anyLong(), any())).thenReturn(new RuntimeModel(TextModelConfig.builder()
                    .baseUrl("https://example.invalid").apiKey("test-only").modelName("deterministic-probe").build(), false));
            CallSubAgentToolArgument argument = new CallSubAgentToolArgument();
            argument.setAgentId(6L); argument.setTask(CURRENT_TASK);
            AgentRequest request = new SubAgentRequestFactory(models, settings,
                    mock(WorkspaceConverter.class), new SkillRootResolver(""),
                    new RequiredSkillPreloader(mock(SkillQueryService.class), new SkillBlockRenderer()),
                    new LocalMemberPromptComposer((workspace, toolSpec) -> ""),
                    ToolListProcessorTestSupport.create(), RuntimeConfigurationTestSupport.create(), List.of(),
                    mock(McpService.class), new CompactionProperties(0.95, 9))
                    .build(argument, member, TeamVO.builder().id(3L).commanderAgentId(7L).teamAgents(List.of(TeamAgentVO.of(member))).build(),
                            ToolExecution.builder().executionId("900").attributes(Map.of(
                                    ExecutionAttributes.SESSION_ID, "10", ExecutionAttributes.AGENT_ID, "7", ExecutionAttributes.TEAM_ID, "3")).build(),
                            null, target.subSessionId(), null, target.priorMessages());
            assertEquals(2, history.size());
            assertEquals(CURRENT_TASK, request.getContextSpec().getContext().getLast().text());
            return request;
        }

        private ToolExecutionManager tools() {
            ToolExecutor artifactWriter = execution -> {
                try {
                    Files.createDirectories(artifact.getParent());
                    Files.writeString(artifact, ARTIFACT);
                    artifactCalls.incrementAndGet();
                    return ToolExecuteResult.success("已写入测试产物");
                } catch (IOException failure) {
                    throw new UncheckedIOException("测试产物写入失败", failure);
                }
            };
            ToolDefinition<ToolExecutor> artifactDefinition = ToolDefinition.<ToolExecutor>builder()
                    .id(ARTIFACT_TOOL).name(ARTIFACT_TOOL).executor(artifactWriter).maxOutput(1024).timeout(10L)
                    .description("仅用于验证委派确实产生文件").parametersJsonSchema("{\"type\":\"object\",\"properties\":{}}")
                    .concurrentPolicy(ConcurrentPolicy.SERIAL).build();
            CommanderMailWakeService wake = mock(CommanderMailWakeService.class);
            when(wake.commanderRoleId(ROOT_EXECUTION_ID)).thenReturn(COMMANDER_AGENT_ID);
            SendMailToAgentTool sender = new SendMailToAgentTool(emails, wake, sessions,
                    mock(MailWakeMisuseDetector.class));
            ToolDefinition<SendMailToAgentTool> mailDefinition = AnnotatedToolTestDefinitions.create(SendMailToAgentTool.class, sender);
            ToolRegistry registry = new ToolRegistry(List.of(artifactDefinition, mailDefinition));
            return new ToolExecutionManager() {
                @Override public ToolRegistry toolRegistry() { return registry; }
                @Override public List<ToolExecuteResult> execute(ToolExecuteCommand command) {
                    List<ToolExecuteResult> results = new ArrayList<>();
                    for (ToolCallRequest call : command.requests()) {
                        ToolDefinition<?> definition = registry.getTool(call.name());
                        assertNotNull(definition);
                        if (call.name().equals(ToolCatalog.SEND_MAIL_TO_AGENT)) mailCalls.incrementAndGet();
                        ToolExecuteResult result = definition.executor().execute(ToolExecution.builder().id(call.id())
                                .executionId(command.executionId()).args(call.arguments()).attributes(command.attributes()).build());
                        assertTrue(result.isSuccess(), result.getToolOutput());
                        result.setId(call.id()); result.setRequestIndex(call.requestIndex()); result.setToolSpecification(definition);
                        results.add(result);
                    }
                    return results;
                }
            };
        }

        @Override public void close() throws Exception { database.close(); }
    }

    private static ChatResponseEntity response(String text, List<ToolCallRequest> calls) {
        return ChatResponseEntity.builder().aiMessageEntity(AiMessageEntity.builder().text(text).toolCalls(calls).build())
                .tokenUsage(TokenUsageEntity.empty()).build();
    }
}
