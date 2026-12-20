package com.summit.dp.execution;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.agent.AgentRequest;
import com.summit.core.agent.Execution;
import com.summit.core.agent.ExecutionState;
import com.summit.core.conf.*;
import com.summit.core.mcp.McpToolScope;
import com.summit.core.mcp.ScopeMcpProvider;
import com.summit.core.model.ModelGateway;
import com.summit.core.model.ModelInvoker;
import com.summit.core.model.ModelProtocol;
import com.summit.core.model.ModelProvider;
import com.summit.core.model.chat.ChatModel;
import com.summit.core.model.command.ModelChatCommand;
import com.summit.core.model.command.ModelCommand;
import com.summit.core.runtime.RuntimeFactory;
import com.summit.core.conversation.api.ChatRequestEntity;
import com.summit.core.conversation.api.ChatResponseEntity;
import com.summit.core.conversation.message.AiMessageEntity;
import com.summit.core.runtime.loop.ExecutionControl;
import com.summit.core.runtime.loop.ExecutionRepository;
import com.summit.core.tool.ToolExecution;
import com.summit.core.workspace.WorkspaceResolver;
import com.summit.ddd.application.vo.Result;
import com.summit.dp.execution.application.service.RuntimeConfigurationService;
import com.summit.dp.execution.infrastructure.persistence.mapper.RuntimeConfigRevisionMapper;
import com.summit.dp.execution.infrastructure.repository.RuntimeConfigRevisionRepositoryImpl;
import com.summit.dp.mcp.application.service.McpService;
import com.summit.dp.session.application.service.ConversationTranscriptService;
import com.summit.dp.session.application.service.ModelContextService;
import com.summit.dp.session.application.service.SessionService;
import com.summit.dp.session.domain.model.Session;
import com.summit.dp.session.domain.repo.SessionRepository;
import com.summit.dp.session.infrastructure.persistence.mapper.SessionMapper;
import com.summit.dp.session.infrastructure.persistence.po.SessionPO;
import com.summit.dp.shared.config.H2SchemaInitializer;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.persistence.MyBatisTypeHandlers;
import com.summit.dp.shared.support.H2TestDatabase;
import com.summit.dp.shared.vo.SessionVO;
import com.summit.dp.turn.application.service.ChatTurnService;
import com.summit.dp.turn.domain.model.SubmitMode;
import com.summit.dp.turn.domain.model.TurnAcceptSnapshot;
import com.summit.dp.turn.domain.model.TurnModelSnapshot;
import com.summit.dp.workflow.application.chat.SubSessionTurnRecorder;
import com.summit.dp.user_configs.application.policy.AgentPermissionMode;
import com.summit.dp.workflow.application.chat.*;
import com.summit.dp.workflow.infrastructure.config.JsonConfig;
import com.summit.dp.workflow.infrastructure.harness.RuntimeConfigurationProviders;
import com.summit.dp.workflow.infrastructure.harness.agent.IChatAgent;
import com.summit.dp.workflow.infrastructure.harness.agent.SubAgent;
import com.summit.dp.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import com.summit.dp.workflow.infrastructure.tools.sub_agent.delegation.DelegationRecorder;
import com.summit.runtime.agent.ChatAgent;
import com.summit.runtime.compact.RequestCompactModelResolver;
import com.summit.runtime.model.DefaultModelGateway;
import com.summit.runtime.workspace.DefaultWorkspaceResolver;
import com.summit.runtime.workspace.LocalWorkspaceProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RuntimeConfigurationIntegrationTest {
    private final ObjectMapper json = new JsonConfig().objectMapper();
    private H2TestDatabase database;
    private RuntimeConfigRevisionMapper rows;
    private RuntimeConfigRevisionRepositoryImpl repository;
    private DataSourceTransactionManager transactionManager;
    private RuntimeConfigurationService configurations;

    @Test
    void concurrentRevisionAllocationRetriesEvenInsideWrittenOuterTransactions() throws Exception {
        RuntimeConfigRevisionRepositoryImpl competing = spy(repository);
        CyclicBarrier firstRevisions = new CyclicBarrier(2);
        AtomicInteger reads = new AtomicInteger();
        doAnswer(invocation -> {
            int revision = (Integer) invocation.callRealMethod();
            if (reads.incrementAndGet() <= 2) firstRevisions.await(10, TimeUnit.SECONDS);
            return revision;
        }).when(competing).latestRevision("MODEL", 31L);
        RuntimeConfigurationService nested = new RuntimeConfigurationService(competing, json, transactionManager);
        SessionMapper sessions = H2TestDatabase.sqlSession(database.sessionFactory(SessionMapper.class))
                .getMapper(SessionMapper.class);
        TransactionTemplate outer = new TransactionTemplate(transactionManager);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<SensitiveDataSpec> first = pool.submit(() -> outer.execute(status -> {
                sessions.insert(SessionPO.builder().id(710L).name("甲事务").build());
                SensitiveDataSpec spec = nested.freezeModel(31L, model("nested-first"));
                status.setRollbackOnly();
                return spec;
            }));
            Future<SensitiveDataSpec> second = pool.submit(() -> outer.execute(status -> {
                sessions.insert(SessionPO.builder().id(711L).name("乙事务").build());
                SensitiveDataSpec spec = nested.freezeModel(31L, model("nested-second"));
                status.setRollbackOnly();
                return spec;
            }));
            SensitiveDataSpec left = first.get(20, TimeUnit.SECONDS);
            SensitiveDataSpec right = second.get(20, TimeUnit.SECONDS);
            assertEquals(Set.of(1, 2), Set.of(left.getVersion(), right.getVersion()));
            assertEquals("nested-first", nested.resolveModel(left.getId(), left.getVersion()).getApiKey());
            assertEquals("nested-second", nested.resolveModel(right.getId(), right.getVersion()).getApiKey());
        }
        assertTrue(reads.get() >= 3, "版本号真实竞争后必须重新查询并分配");
        assertNull(sessions.selectById(710L));
        assertNull(sessions.selectById(711L));
        assertEquals(2L, rows.selectCount(null), "外层回滚不能撤销已独立提交的配置版本");
    }

    @BeforeEach
    void setup() throws Exception {
        database = H2TestDatabase.create("RuntimeConfigurationIntegrationTest");
        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        MyBatisTypeHandlers.registerAll(configuration);
        configuration.addMapper(RuntimeConfigRevisionMapper.class);
        MybatisSqlSessionFactoryBean factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(database);
        factory.setConfiguration(configuration);
        rows = H2TestDatabase.sqlSession(factory.getObject()).getMapper(RuntimeConfigRevisionMapper.class);
        repository = new RuntimeConfigRevisionRepositoryImpl(rows);
        transactionManager = new DataSourceTransactionManager(database);
        configurations = new RuntimeConfigurationService(repository, json, transactionManager);
    }

    @AfterEach
    void shutdown() { database.shutdown(); }

    @Test
    void compactionSelectionUsesTheFrozenRevisionAndKeepsItsCredentialsOutOfExecutionSnapshots() throws Exception {
        TextModelConfig reused = model("main-model-secret").toBuilder().protocol(ModelProtocol.OPENAI)
                .reuseModelForCompaction(true).build();
        SensitiveDataSpec first = configurations.freezeModel(31L, reused);
        TextModelConfig independent = reused.toBuilder().reuseModelForCompaction(false)
                .compactModel(new CompactModelConfig("https://compact.example/v1", "compact-secret-canary", "summary"))
                .build();
        SensitiveDataSpec second = configurations.freezeModel(31L, independent);
        assertEquals(first.getVersion() + 1, second.getVersion());
        assertEquals(reused, configurations.resolveModel(first.getId(), first.getVersion()));
        assertEquals(independent, configurations.resolveModel(second.getId(), second.getVersion()));

        List<TextModelConfig> selected = new ArrayList<>();
        ModelGateway gateway = DefaultModelGateway.withBuiltInBindings(List.of(new ModelProvider<TextModelConfig, ChatModel>() {
            public ModelProtocol protocol() { return ModelProtocol.OPENAI; }
            public Class<TextModelConfig> configType() { return TextModelConfig.class; }
            public Class<ChatModel> modelType() { return ChatModel.class; }
            public ChatModel create(TextModelConfig config) {
                selected.add(config);
                // 网关会把返回值拿去结算用量：这里给一个真实形状的空响应，代替旧的「只捕获配置」假 provider。
                return request -> ChatResponseEntity.builder()
                        .aiMessageEntity(AiMessageEntity.builder().text("summary").build()).build();
            }
        }));
        RequestCompactModelResolver resolver = new RequestCompactModelResolver(configurations::resolveModel);
        // 网关取模型时会记下这一行实际选中的连接：选哪一套连接、压缩档参数对不对，都看这里。
        for (SensitiveDataSpec spec : List.of(first, second)) {
            RequestCompactModelResolver.CompactionModel compact = resolver.resolve(
                    AgentRequest.builder().modelConfigSpec(spec).build());
            assertNotNull(compact);
            gateway.invoke(compact.config(), ModelChatCommand.class, () -> ModelChatCommand.builder()
                    .chatRequest(ChatRequestEntity.builder().messages(List.of()).tools(List.of()).build()).build());
        }
        assertEquals("main-model-secret", selected.getFirst().getApiKey());
        assertEquals("https://compact.example/v1", selected.getLast().getBaseUrl());
        assertEquals("compact-secret-canary", selected.getLast().getApiKey());
        assertEquals("summary", selected.getLast().getModelName());
        assertTrue(json.writeValueAsString(independent).contains("compact-secret-canary"));
        String snapshot = json.writeValueAsString(Execution.builder().id("compact-config")
                .agentRequest(AgentRequest.builder().modelConfigSpec(second).build()).build());
        assertFalse(snapshot.contains("compact-secret-canary"));
        SensitiveDataSpec restored = json.readValue(snapshot, Execution.class).getAgentRequest().getModelConfigSpec();
        assertEquals(second.getId().longValue(), restored.getId().longValue());
        assertEquals(second.getVersion(), restored.getVersion());
    }

    @Test
    void changedCredentialsAndSettingsCreateImmutableRevisionsThatSurviveServiceRestart() {
        TextModelConfig original = model("original-model-secret");
        SensitiveDataSpec first = configurations.freezeModel(31L, original);
        assertEquals(first, configurations.freezeModel(31L, original.toBuilder().build()));
        TextModelConfig changed = original.toBuilder().apiKey("updated-model-secret").maxTokens(2048).build();
        SensitiveDataSpec second = configurations.freezeModel(31L, changed);
        assertEquals(1, first.getVersion());
        assertEquals(2, second.getVersion());
        assertEquals(first.getId(), second.getId());
        RuntimeConfigurationService restarted = new RuntimeConfigurationService(repository, json, transactionManager);
        assertEquals(original, restarted.resolveModel(first.getId(), first.getVersion()));
        assertEquals(changed, restarted.resolveModel(second.getId(), second.getVersion()));
        assertEquals(2, rows.selectCount(null));
        assertTrue(assertThrows(ClientException.class, () -> restarted.resolveModel(31L, 99)).getMessage().contains("version=99"));
        assertThrows(ClientException.class, () -> restarted.resolveModel(32L, 1));
        assertThrows(ClientException.class, () -> repository.updateById(repository.findRevision("MODEL", 31L, 1).orElseThrow()));
    }

    @Test
    void mcpRevisionsFreezeTheWholeServerSetAndIgnoreMapInsertionOrder() {
        configurations.freezeModel(1L, model("independent-model-secret"));
        LinkedHashMap<String, String> headers = new LinkedHashMap<>();
        headers.put("Authorization", "original-mcp-secret");
        headers.put("X-Trace", "trace");
        SensitiveDataSpec first = configurations.freezeMcp(mcp(headers));
        LinkedHashMap<String, String> reversed = new LinkedHashMap<>();
        reversed.put("X-Trace", "trace");
        reversed.put("Authorization", "original-mcp-secret");
        assertEquals(first, configurations.freezeMcp(mcp(reversed)));
        SensitiveDataSpec second = configurations.freezeMcp(mcp(Map.of("Authorization", "new-mcp-secret")));
        assertEquals(2, second.getVersion());
        assertEquals(headers, ((McpConfig.StreamableHttp) configurations.resolveMcp(first.getId(), 1).getMcp().getFirst().conf()).headers());
        assertNull(configurations.freezeMcp(null));
        assertThrows(ClientException.class, () -> configurations.resolveMcp(first.getId(), 3));
        assertEquals("independent-model-secret", configurations.resolveModel(first.getId(), 1).getApiKey());
    }

    @Test
    void rootRequestAndBothAgentsUsePersistedReferencesAfterSnapshotRestore() throws Exception {
        TextModelConfig model = model("model-secret-canary");
        McpConfig mcp = mcp(Map.of("Authorization", "mcp-secret-canary"));
        assertTrue(json.writeValueAsString(model).contains("model-secret-canary"));
        assertTrue(json.writeValueAsString(mcp).contains("mcp-secret-canary"));
        configurations.freezeModel(31L, model("previous-model-secret"));
        configurations.freezeMcp(mcp(Map.of("Authorization", "previous-mcp-secret")));
        McpService mcpService = mock(McpService.class);
        when(mcpService.currentConfig()).thenReturn(mcp);
        // 用具名参数装配：以前这里是 18 个位置参数、其中一堆 null —— settingsProvider 就是
        // 第 6 位那个 null，字段变成必填之后没人会发现（编译通过、运行期 NPE）。
        SessionService sessions = mock(SessionService.class);
        when(sessions.findById(201L)).thenReturn(Result.success(SessionVO.builder().id(201L).build()));
        SessionRepository sessionRows = mock(SessionRepository.class);
        when(sessionRows.findById(201L)).thenReturn(Optional.of(Session.builder()
                .id(201L).rootSessionId(0L).historyRevision(1L).build()));
        ModelContextService modelContext = mock(ModelContextService.class);
        when(modelContext.find(201L)).thenReturn(Optional.empty());
        RequestPreparer preparer = RequestPreparerTestSupport.builder()
                .sessionService(sessions)
                .sessionRepository(sessionRows)
                .modelContextService(modelContext)
                .mcpService(mcpService)
                .runtimeConfigurations(configurations)
                .build();
        RuntimeContext context = RuntimeContextTestSupport.beforeAdmission(ExecutionContext.root(201L, "101", null, 31L,
                AgentPermissionMode.APPROVAL_REQUIRED), null, null,
                SessionVO.builder().id(201L).build(), List.of(), null, model, AgentPermissionMode.APPROVAL_REQUIRED,
                SubmitMode.AUTO, null);
        AgentRequest request = preparer.buildRequest("prompt", context, List.of());
        assertNotNull(request.getModelConfigSpec());
        assertEquals(31L, request.getModelConfigSpec().getId().longValue());
        assertEquals(2, request.getModelConfigSpec().getVersion());
        assertNotNull(request.getMcpConfigSpec());
        assertEquals(2, request.getMcpConfigSpec().getVersion());
        Execution original = Execution.builder().id("101").executionState(ExecutionState.SUSPENDED).agentRequest(request).build();
        String snapshot = json.writeValueAsString(original);
        assertFalse(snapshot.contains("model-secret-canary"));
        assertFalse(snapshot.contains("mcp-secret-canary"));
        configurations.freezeModel(31L, model.toBuilder().apiKey("changed").build());
        configurations.freezeMcp(mcp(Map.of("Authorization", "changed")));
        AtomicInteger selected = new AtomicInteger();
        ModelGateway gateway = new ModelGateway() {
            @Override
            public <CF extends ModelConfig, R, C extends ModelCommand<CF, R>> ModelInvoker<C, R> invoker(CF config,
                                                                                                      Class<C> commandType) {
                assertEquals(model.toBuilder().maxRetries(0).build(), config);
                selected.incrementAndGet();
                return command -> null;
            }

            @Override
            public <CF extends ModelConfig, R, C extends ModelCommand<CF, R>> R invoke(CF config, Class<C> commandType,
                                                                                     Supplier<C> command) {
                throw new UnsupportedOperationException("本用例只校验运行时装配时选中的连接");
            }
        };
        RuntimeFactory runtimes = (invoker, workspace, scope) -> execution -> execution;
        ScopeMcpProvider scopes = config -> { assertEquals(mcp, config); return McpToolScope.EMPTY; };
        DefaultWorkspaceResolver workspaces = new DefaultWorkspaceResolver(List.of(new LocalWorkspaceProvider()));
        try (AnnotationConfigApplicationContext application = new AnnotationConfigApplicationContext()) {
            application.registerBean(RuntimeConfigurationService.class, () -> configurations);
            application.registerBean(RuntimeFactory.class, () -> runtimes);
            application.registerBean(ModelGateway.class, () -> gateway);
            application.registerBean(WorkspaceResolver.class, () -> workspaces);
            application.registerBean(ScopeMcpProvider.class, () -> scopes);
            application.registerBean(ExecutionRepository.class, () -> mock(ExecutionRepository.class));
            application.registerBean(ExecutionControl.class, () -> mock(ExecutionControl.class));
            application.registerBean(SessionExecutionRegistry.class, SessionExecutionRegistry::new);
            application.register(IChatAgent.class, SubAgent.class, RuntimeConfigurationProviders.class);
            application.refresh();
            for (ChatAgent agent : List.of(application.getBean(IChatAgent.class), application.getBean(SubAgent.class))) {
                // 旧格式（readTree + LegacyExecutionSnapshotAdapter）兼容分支已随旧数据下线，
                // 现在检查点就是 Execution 的流式 JSON：直接反序列化即可。
                Execution restored = json.readValue(snapshot, Execution.class);
                agent.execute(restored);
                assertFalse(json.writeValueAsString(restored).contains("model-secret-canary"));
                assertFalse(json.writeValueAsString(restored).contains("mcp-secret-canary"));
            }
        }
        assertEquals(2, selected.get());
    }

    @Test
    void concurrentFreezesDeduplicatePayloadsAndAllocateDistinctRevisions() throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(6)) {
            List<Future<SensitiveDataSpec>> pending = new ArrayList<>();
            for (int index = 0; index < 12; index++) {
                int payload = index % 3;
                pending.add(pool.submit(() -> {
                    start.await();
                    return configurations.freezeModel(31L, model("concurrent-" + payload));
                }));
            }
            start.countDown();
            Set<Integer> versions = new HashSet<>();
            for (Future<SensitiveDataSpec> future : pending) versions.add(future.get(15, TimeUnit.SECONDS).getVersion());
            assertEquals(Set.of(1, 2, 3), versions);
            assertEquals(3, rows.selectCount(null));
        }
    }

    @Test
    void configurationVersionsCommitIndependentlyOfAdmissionRollback() {
        TransactionTemplate admission = new TransactionTemplate(transactionManager);
        SensitiveDataSpec spec = admission.execute(status -> {
            SensitiveDataSpec pinned = configurations.freezeModel(31L, model("committed-secret"));
            status.setRollbackOnly();
            return pinned;
        });
        assertNotNull(spec);
        assertEquals("committed-secret", configurations.resolveModel(spec.getId(), spec.getVersion()).getApiKey());
        assertThrows(ClientException.class, () -> configurations.freezeModel(null, model("bad")));
        assertThrows(ClientException.class, () -> configurations.resolveModel(31L, 0));
    }

    @Test
    void childTurnMetadataUsesThePinnedModelRatherThanTheCurrentConfiguration() {
        SensitiveDataSpec pinned = configurations.freezeModel(31L, model("original"));
        configurations.freezeModel(31L, model("changed").toBuilder().modelName("changed-model").build());
        ChatTurnService turns = mock(ChatTurnService.class);
        ConversationTranscriptService transcript = mock(ConversationTranscriptService.class);
        AgentRequest request = AgentRequest.builder().executionId("101").modelConfigSpec(pinned).build();
        new DelegationRecorder(new SubSessionTurnRecorder(turns, transcript, configurations)).record(201L,
                ToolExecution.builder().eventMetaData(Map.of()).build(), request, 202L, "202", null, "任务");
        // 业务侧不记录提供方名：请求里只有协议与端点，元数据留空。
        verify(turns).acceptTurn(202L, 201L, null, 101L, TurnAcceptSnapshot.plain(TurnModelSnapshot.of("model", null, null)));
    }

    @Test
    void repeatedBootstrapKeepsTheVersionStoreAndPinnedRevisions() throws Exception {
        H2TestDatabase legacy = H2TestDatabase.create("RuntimeConfigurationIntegrationTest");
        try {
            H2SchemaInitializer initializer = new H2SchemaInitializer();
            MybatisConfiguration configuration = new MybatisConfiguration();
            configuration.setMapUnderscoreToCamelCase(true);
            MyBatisTypeHandlers.registerAll(configuration);
            configuration.addMapper(RuntimeConfigRevisionMapper.class);
            MybatisSqlSessionFactoryBean factory = new MybatisSqlSessionFactoryBean();
            factory.setDataSource(legacy);
            factory.setConfiguration(configuration);
            RuntimeConfigRevisionMapper revisions = H2TestDatabase.sqlSession(factory.getObject()).getMapper(RuntimeConfigRevisionMapper.class);
            RuntimeConfigurationService service = new RuntimeConfigurationService(new RuntimeConfigRevisionRepositoryImpl(revisions),
                    json, new DataSourceTransactionManager(legacy));
            SensitiveDataSpec pinned = service.freezeModel(31L, model("preserved"));
            assertEquals(0, initializer.initialize(legacy), "重复建库必须幂等");
            assertEquals("preserved", service.resolveModel(pinned.getId(), pinned.getVersion()).getApiKey());
            assertEquals(1, revisions.selectCount(null));
        } finally {
            legacy.shutdown();
        }
    }

    private static TextModelConfig model(String apiKey) {
        return TextModelConfig.builder().protocol(ModelProtocol.OPENAI).apiKey(apiKey).baseUrl("https://example.invalid")
                .modelName("model").timeout(Duration.ofMillis(1250)).maxTokens(1024).build();
    }

    private static McpConfig mcp(Map<String, String> headers) {
        McpConfig config = new McpConfig();
        config.setMcp(List.of(new McpConfig.MCP("server", null, McpTransport.STREAMABLE_HTTP,
                new McpConfig.StreamableHttp("https://example.invalid/mcp", headers, Duration.ofSeconds(3), Duration.ofSeconds(4)), 100)));
        return config;
    }
}
