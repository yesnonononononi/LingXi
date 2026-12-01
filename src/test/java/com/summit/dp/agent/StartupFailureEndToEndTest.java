package com.summit.dp.agent;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.summit.core.agent.*;
import com.summit.core.conversation.event.RuntimeEventPublisher;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.core.runtime.loop.ExecutionControl;
import com.summit.dp.execution.ExecutionAttributes;
import com.summit.dp.execution.ExecutionEventMetadata;
import com.summit.dp.execution.ExecutionRepositoryTestFactory;
import com.summit.dp.execution.application.service.ExecutionLocator;
import com.summit.dp.execution.domain.repository.ExecutionRepository;
import com.summit.dp.execution.infrastructure.persistence.mapper.ExecutionMapper;
import com.summit.dp.execution.infrastructure.persistence.po.ExecutionPO;
import com.summit.dp.execution.infrastructure.repository.ExecutionRepositoryImpl;
import com.summit.dp.session.application.service.ModelContextService;
import com.summit.dp.session.application.service.SessionTokenAuditCollector;
import com.summit.dp.session.domain.model.Session;
import com.summit.dp.session.domain.repo.SessionRepository;
import com.summit.dp.shared.persistence.MyBatisTypeHandlers;
import com.summit.dp.shared.support.H2TestDatabase;
import com.summit.dp.shared.vo.SessionVO;
import com.summit.dp.turn.application.service.ChatTurnService;
import com.summit.dp.turn.application.service.impl.ChatTurnServiceImpl;
import com.summit.dp.turn.infrastructure.persistence.mapper.ChatTurnMapper;
import com.summit.dp.turn.infrastructure.persistence.po.ChatTurnPO;
import com.summit.dp.turn.infrastructure.persistence.repository.ChatTurnRepositoryImpl;
import com.summit.dp.user_configs.application.policy.AgentPermissionMode;
import com.summit.dp.workflow.application.chat.*;
import com.summit.dp.workflow.application.lifecycle.StartupFailureCloser;
import com.summit.dp.workflow.infrastructure.config.JsonConfig;
import com.summit.dp.workflow.infrastructure.harness.LocalExecutionRepository;
import com.summit.dp.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import com.summit.dp.workflow.infrastructure.listener.agent.AgentEventListener;
import com.summit.dp.workflow.infrastructure.listener.turn.ChatTurnRuntimeListener;
import com.summit.dp.workflow.infrastructure.stream.SseEventPublisher;
import com.summit.runtime.loop.DefaultExecutionController;
import com.summit.runtime.loop.DefaultRuntimeLifeStyleManager;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import com.summit.dp.turn.domain.model.SubmitMode;

/**
 * 启动失败的端到端链路：服务端收口之后，客户端<b>真的</b>收到 EXECUTION_FAILED。
 *
 * <p><b>为什么必须有这个测试</b>：其余用例全都把 {@code SseEventPublisher} 或 emitter mock 掉，
 * 断言退化成「某个 mock 被调用过」——把广播那一环整个删掉也照样绿，前端却会永远停在「生成中」。
 * 只有这里用<b>真实 emitter</b> 接一条真实 SSE 链，逐环都是生产实现：
 * {@code LocalExecutionRepository} / {@code DefaultExecutionController} /
 * {@code DefaultRuntimeLifeStyleManager} / {@code RuntimeEventPublisher} / {@code AgentEventListener} /
 * {@code ChatTurnRuntimeListener} /
 * {@code ChatTurnServiceImpl}（H2 真表）。只 mock 模型调用与请求准备。</p>
 */
class StartupFailureEndToEndTest {

    private static final long ROOT_SESSION_ID = 500L;
    private static final String EXECUTION_ID = "2105000000000000001";
    private static final long TURN_ID = 9001L;

    /** 记录真实 emitter 上收到的事件名（而不是 mock 掉 emitter 只数调用次数）。 */
    private static final class RecordingEmitter extends SseEmitter {
        private final List<String> frames = new ArrayList<>();

        RecordingEmitter() {
            super(0L);
        }

        @Override
        public void send(SseEventBuilder builder) throws java.io.IOException {
            StringBuilder text = new StringBuilder();
            for (SseEmitter.DataWithMediaType item : builder.build()) {
                text.append(item.getData());
            }
            frames.add(text.toString());
            super.send(builder);
        }
    }

    private H2TestDatabase database;
    private TransactionTemplate transaction;
    private ExecutionMapper executionMapper;
    private ChatTurnMapper chatTurnMapper;
    private RecordingEmitter emitter;
    private SseEventPublisher publisher;
    private LocalExecutionRepository repository;
    private AgentWorkflowOrchestrator orchestrator;
    private SessionExecutionRegistry registry;
    private PreparedChatExecutor executor;

    @BeforeEach
    void setup() throws Exception {
        database = H2TestDatabase.create("StartupFailureEndToEndTest");
        MybatisConfiguration configuration = new MybatisConfiguration();

        MyBatisTypeHandlers.registerAll(configuration);
        configuration.addMapper(ExecutionMapper.class);
        configuration.addMapper(ChatTurnMapper.class);
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(configuration, "test");
        TableInfoHelper.initTableInfo(assistant, ExecutionPO.class);
        TableInfoHelper.initTableInfo(assistant, ChatTurnPO.class);
        MybatisSqlSessionFactoryBean factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(database);
        factory.setConfiguration(configuration);
        SqlSessionFactory sessionFactory = factory.getObject();
        executionMapper = new org.mybatis.spring.SqlSessionTemplate(sessionFactory).getMapper(ExecutionMapper.class);
        chatTurnMapper = new org.mybatis.spring.SqlSessionTemplate(sessionFactory).getMapper(ChatTurnMapper.class);
        transaction = new TransactionTemplate(new DataSourceTransactionManager(database));

        SessionRepository sessionRepository = mock(SessionRepository.class);
        when(sessionRepository.findById(ROOT_SESSION_ID)).thenReturn(Optional.of(
                Session.builder().id(ROOT_SESSION_ID).rootSessionId(Session.ROOT_SESSION_ID).build()));
        ExecutionLocator identity = new ExecutionLocator(new ExecutionRepositoryImpl(executionMapper), sessionRepository);

        ChatTurnService chatTurnService = new ChatTurnServiceImpl(new ChatTurnRepositoryImpl(chatTurnMapper));

        publisher = new SseEventPublisher() {
            @Override
            protected SseEmitter newEmitter() {
                return emitter;
            }
        };
        emitter = new RecordingEmitter();
        // 先连上流：客户端「连接与心跳都正常」，随后服务端收口失败。
        publisher.connect(ROOT_SESSION_ID);

        AgentEventListener agentEvents = new AgentEventListener(new JsonConfig().objectMapper(),
                publisher, identity, mock(SessionTokenAuditCollector.class));
        RuntimeEventPublisher events = new RuntimeEventPublisher(List.of(
                new ChatTurnRuntimeListener(chatTurnService),
                agentEvents,
                new NoopRuntimeListener()));
        repository = ExecutionRepositoryTestFactory.create(executionMapper,
                new JsonConfig().objectMapper(), chatTurnService);

        orchestrator = mock(AgentWorkflowOrchestrator.class);
        when(orchestrator.execute(any(RuntimeContext.class), any(Execution.class)))
                .thenThrow(new IllegalStateException("模型不可用"));
        ExecutionControl control = new DefaultExecutionController(() -> null, repository, events,
                new DefaultRuntimeLifeStyleManager(events));
        registry = new SessionExecutionRegistry();
        @SuppressWarnings("unchecked")
        ObjectProvider<com.summit.core.runtime.loop.ExecutionRepository> repositoryProvider = mock(ObjectProvider.class);
        when(repositoryProvider.getIfAvailable()).thenReturn(repository);
        executor = new PreparedChatExecutor(orchestrator, mock(RequestPreparer.class),
                mock(ModelContextService.class), registry, control,
                new StartupFailureCloser(control, repositoryProvider));
    }

    @AfterEach
    void shutdown() {
        publisher.close();
        database.shutdown();
    }

    /** 占位监听器：证明 RuntimeEventPublisher 按列表顺序回调，业务监听器都在链上。 */
    private static final class NoopRuntimeListener
            implements com.summit.core.runtime.RuntimeListener {
        @Override
        public int order() {
            return 0;
        }
    }

    private static Execution execution() {
        AgentRequest request = AgentRequest.builder()
                .executionId(EXECUTION_ID)
                .contextSpec(ContextSpec.builder().context(List.of(UserMessageEntity.from("你好"))).build())
                .runtimeParameters(AgentRuntimeParameters.builder()
                        .attributes(Map.of(ExecutionAttributes.SESSION_ID, String.valueOf(ROOT_SESSION_ID)))
                        .eventMetaData(ExecutionEventMetadata.of(ROOT_SESSION_ID, ROOT_SESSION_ID, TURN_ID, null, 3L))
                        .build())
                .build();
        return Execution.builder().id(EXECUTION_ID).agentRequest(request)
                .executionState(ExecutionState.CREATED).messages(List.of()).build();
    }

    private static RuntimeContext context(Execution execution) {
        ExecutionContext executionContext = ExecutionContext.root(ROOT_SESSION_ID, EXECUTION_ID, null, 7L,
                AgentPermissionMode.FULL_ACCESS);
        RuntimeContext context = RuntimeContextTestSupport.beforeAdmission(executionContext, null, null,
                SessionVO.builder().id(ROOT_SESSION_ID).historyRevision(3L).build(),
                List.of(), null, null, AgentPermissionMode.FULL_ACCESS,
                SubmitMode.AUTO, UserMessageEntity.from("你好")).withTurnId(TURN_ID);
        return context.withExecution(execution);
    }

    /** 先造出「已受理」的现实：轮次行 + 执行行（CREATED）都在库里。 */
    private void persistAccepted(Execution execution) {
        transaction.executeWithoutResult(status -> {
            ChatTurnPO turn = new ChatTurnPO();
            turn.setId(TURN_ID);
            turn.setVersion(1L);
            turn.setSessionId(ROOT_SESSION_ID);
            turn.setExecutionId(Long.valueOf(EXECUTION_ID));
            turn.setStatus("ACCEPTED");
            turn.setCreatedAt(java.time.Instant.now());
            turn.setUpdatedAt(java.time.Instant.now());
            chatTurnMapper.insert(turn);
            repository.save(execution);
        });
    }

    @Test
    @DisplayName("启动失败后真实 emitter 上确实收到 EXECUTION_FAILED，且轮次已收成 FAILED")
    void startupFailureReachesRealEmitter() {
        Execution execution = execution();
        persistAccepted(execution);

        assertThrows(IllegalStateException.class, () -> executor.run(context(execution)));

        String all = String.join("\n", emitter.frames);
        assertTrue(all.contains("EXECUTION_FAILED"),
                "真实 emitter 必须收到失败终态事件，否则前端永远停在生成中");

        ChatTurnPO turn = chatTurnMapper.selectById(TURN_ID);
        assertEquals("FAILED", turn.getStatus());
        assertEquals("模型不可用", turn.getErrorReason());

        ExecutionPO row = executionMapper.selectById(Long.valueOf(EXECUTION_ID));
        assertEquals(4, row.getStatus(), "执行行必须落 FAILED 终态");
    }

    @Test
    @DisplayName("内存已改成 SUSPENDED 但挂起检查点回滚时，仍必须以持久化 RUNNING 收口为 FAILED 并通知前端")
    void rolledBackSuspensionCheckpointStillClosesExecutionAndNotifiesFailure() {
        Execution execution = execution();
        persistAccepted(execution);
        execution.startChecked();
        repository.save(execution);
        registry.acquire(EXECUTION_ID);
        when(orchestrator.execute(any(RuntimeContext.class), any(Execution.class))).thenAnswer(invocation -> {
            Execution running = invocation.getArgument(1);
            running.suspendChecked();
            throw new RuntimeException("模拟挂起检查点落盘回滚");
        });

        assertThrows(RuntimeException.class, () -> executor.run(context(execution)));

        String all = String.join("\n", emitter.frames);
        assertTrue(all.contains("EXECUTION_FAILED"),
                "落盘回滚后真实 emitter 必须收到 EXECUTION_FAILED，否则卡片与停止按钮永久卡死");
        assertEquals(ExecutionState.FAILED, execution.getExecutionState());
        assertFalse(registry.isActive(EXECUTION_ID), "泄露的控制槽位必须释放");

        ChatTurnPO turn = chatTurnMapper.selectById(TURN_ID);
        assertEquals("FAILED", turn.getStatus());

        ExecutionPO row = executionMapper.selectById(Long.valueOf(EXECUTION_ID));
        assertEquals(4, row.getStatus(), "持久化状态仍为 RUNNING 时必须收成 FAILED");
    }
}
