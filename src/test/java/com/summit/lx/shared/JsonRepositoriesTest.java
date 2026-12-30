package com.summit.lx.shared;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.ddd.infrastructure.repository.json.JsonListCodec;
import com.summit.lx.agent.domain.model.Agent;
import com.summit.lx.agent.domain.model.AgentKind;
import com.summit.lx.agent.infrastructure.repository.AgentRepositoryImpl;
import com.summit.lx.mcp.domain.model.Mcp;
import com.summit.lx.mcp.domain.model.McpAuth;
import com.summit.lx.mcp.infrastructure.persistence.po.McpPO;
import com.summit.lx.mcp.infrastructure.repository.McpRepositoryImpl;
import com.summit.lx.model.infrastructure.persistence.po.ModelConfigPO;
import com.summit.lx.model.infrastructure.repo.ModelConfigRepositoryImpl;
import com.summit.lx.model.domain.model.ModelCapability;
import com.summit.lx.model.domain.model.ModelConfig;
import com.summit.lx.personalization.domain.model.Personalization;
import com.summit.lx.personalization.domain.model.ReplyStylePreset;
import com.summit.lx.personalization.infrastructure.repository.PersonalizationRepositoryImpl;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.support.H2TestDatabase;
import com.summit.lx.team.domain.model.Team;
import com.summit.lx.team.domain.model.TeamMember;
import com.summit.lx.team.infrastructure.repository.TeamRepositoryImpl;
import com.summit.lx.user_configs.domain.model.UserConfig;
import com.summit.lx.user_configs.infrastructure.persistence.po.UserConfigPO;
import com.summit.lx.user_configs.infrastructure.repository.UserConfigRepositoryImpl;
import com.summit.lx.workflow.infrastructure.config.JsonConfig;
import com.summit.lx.workspace.domain.model.Workspace;
import com.summit.lx.workspace.infrastructure.repository.WorkspaceRepositoryImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

class JsonRepositoriesTest {
    @TempDir Path directory;
    private H2TestDatabase database;
    private McpRepositoryImpl mcps;
    private ModelConfigRepositoryImpl models;
    private UserConfigRepositoryImpl users;
    private TransactionTemplate transaction;
    private PersonalizationRepositoryImpl personalizations;

    @BeforeEach
    void setup() {
        database = H2TestDatabase.create("JsonRepositoriesTest");
        personalizations = new PersonalizationRepositoryImpl( path("personalization").toString());
        mcps = new McpRepositoryImpl(new ObjectMapper(), path("mcp").toString());
        models = new ModelConfigRepositoryImpl(path("models").toString());
        users = new UserConfigRepositoryImpl(path("users").toString());
        transaction = new TransactionTemplate(new DataSourceTransactionManager(database));
    }

    /** 造一份「升级前就存在」的文件：JSON 是唯一真源，历史记录只能从文件里来。 */
    private static <P> void seed(Path file, Class<P> type, List<P> records) {
        new JsonListCodec<>(type).write(file, records);
    }

    @AfterEach
    void cleanup() { database.shutdown(); }

    private Path path(String name) { return directory.resolve(name + ".json"); }

    @Test
    void startupFixtureLoadsProtocolSettingsAndKeepsLegacyDefaults() throws Exception {
        try (InputStream fixture = getClass().getResourceAsStream("/mcp-startup.json")) {
            assertNotNull(fixture);
            Files.copy(fixture, path("mcp"));
        }
        String original = Files.readString(path("mcp"));
        assertTrue(mcps.findEnabled().isEmpty());
        Mcp configured = mcps.findById(1L).orElseThrow();
        assertEquals("2025-11-25", configured.getProtocolVersion());
        assertEquals(Boolean.FALSE, configured.getAutoHealthCheck());
        assertEquals(Duration.ofSeconds(45), configured.getHealthCheckInterval());
        assertEquals(Duration.ofSeconds(90), configured.getReconnectInterval());
        Mcp legacy = mcps.findById(2L).orElseThrow();
        assertNull(legacy.getProtocolVersion());
        assertNull(legacy.getAutoHealthCheck());
        assertNull(legacy.getHealthCheckInterval());
        assertNull(legacy.getReconnectInterval());
        assertEquals(original, Files.readString(path("mcp")));
    }

    @Test
    void mcpOAuthConfigSurvivesLegacyJsonAndReopen() {
        seed(path("mcp"), McpPO.class, List.of(McpPO.builder()
                .id(77L)
                .name("oauth-legacy")
                .transport("streamable-http")
                .url("https://mcp.example.test")
                .auth("{\"mode\":\"oauth\",\"clientId\":null,\"scopes\":[],\"authorizationServer\":null,\"oauth\":true}")
                .build()));
        Mcp imported = mcps.findById(77L).orElseThrow();
        assertTrue(imported.resolveAuth().isOauth());

        imported.changeAuth(new McpAuth(McpAuth.MODE_OAUTH, "cid-1", List.of("read"), "https://auth.example.test"));
        mcps.updateById(imported);

        McpRepositoryImpl reopened = new McpRepositoryImpl(new ObjectMapper(), path("mcp").toString());
        Mcp reloaded = reopened.findById(77L).orElseThrow();
        assertTrue(reloaded.resolveAuth().isOauth());
        assertEquals("cid-1", reloaded.resolveAuth().clientId());
        assertEquals(List.of("read"), reloaded.resolveAuth().scopes());
        assertEquals("https://auth.example.test", reloaded.resolveAuth().authorizationServer());
    }

    @Test
    void providerSourceSurvivesImportReopenRollbackAndExplicitDisable() {
        seed(path("models"), ModelConfigPO.class, List.of(ModelConfigPO.builder().id(44L).modelName("provider-model").baseUrl("http://localhost")
                .providerConfigId(7L).useProvider(true).build()));
        ModelConfig imported = models.findById(44L).orElseThrow();
        assertTrue(imported.isUseProvider());
        assertNull(imported.getApiKey());
        ModelConfigRepositoryImpl reopened = new ModelConfigRepositoryImpl(path("models").toString());
        assertTrue(reopened.findById(44L).orElseThrow().isUseProvider());
        transaction.executeWithoutResult(status -> {
            ModelConfig pending = models.findById(44L).orElseThrow();
            pending.changeUseProvider(false);
            models.updateById(pending);
            status.setRollbackOnly();
        });
        assertTrue(reopened.findById(44L).orElseThrow().isUseProvider());
        imported.changeUseProvider(false);
        imported.changeApiKey("own-key");
        models.updateById(imported);
        assertFalse(reopened.findById(44L).orElseThrow().isUseProvider());
        assertEquals("own-key", reopened.findById(44L).orElseThrow().getApiKey());
    }

    @Test
    void legacyJsonWithoutSourceFlagKeepsItsOwnCredential() throws Exception {
        Files.writeString(path("models"), """
                [{"id":45,"modelName":"legacy","baseUrl":"http://localhost","apiKey":"old-key","providerConfigId":7}]
                """);
        ModelConfig legacy = models.findById(45L).orElseThrow();
        assertFalse(legacy.isUseProvider());
        assertEquals("old-key", legacy.getApiKey());
    }

    @Test
    void visionSurvivesImportReopenAndTransactionRollback() {
        seed(path("models"), ModelConfigPO.class, List.of(ModelConfigPO.builder().id(43L).modelName("custom-name").baseUrl("http://localhost")
                .apiKey("key").vision(true).build()));
        ModelConfig imported = models.findById(43L).orElseThrow();
        assertTrue(imported.isVision());
        ModelConfigRepositoryImpl reopened = new ModelConfigRepositoryImpl(path("models").toString());
        assertTrue(reopened.findById(43L).orElseThrow().isVision());
        transaction.executeWithoutResult(status -> {
            ModelConfig pending = models.findById(43L).orElseThrow();
            pending.changeVision(false);
            models.updateById(pending);
            status.setRollbackOnly();
        });
        assertTrue(reopened.findById(43L).orElseThrow().isVision());
        imported.changeVision(false);
        models.updateById(imported);
        assertFalse(reopened.findById(43L).orElseThrow().isVision());
    }

    @Test
    void migratePreservesIdsCredentialsAndTimestamps() {
        Instant now = Instant.parse("2026-10-03T01:02:03Z");
        seed(path("models"), ModelConfigPO.class, List.of(ModelConfigPO.builder().id(42L).modelName("模型甲").baseUrl("http://localhost")
                .apiKey("secret").createTime(now).build()));
        seed(path("mcp"), McpPO.class, List.of(McpPO.builder().id(8L).name("服务甲").transport("stdio").status(1)
                .command("[\"node\",\"server.js\"]").env("{\"TOKEN\":\"secret\"}").createTime(now).build()));
        seed(path("users"), UserConfigPO.class, List.of(UserConfigPO.builder().id(1L)
                .model(UserConfigPO.Model.builder().id(42L).reasoningEffort("high").build())
                .workspace(UserConfigPO.Workspace.builder().type("local").build())
                .ui(UserConfigPO.Ui.builder().theme("DARK").build())
                .createTime(now).build()));
        assertEquals("secret", models.findById(42L).orElseThrow().getApiKey());
        assertEquals(List.of("node", "server.js"), mcps.findById(8L).orElseThrow().getCommand());
        assertEquals(Map.of("TOKEN", "secret"), mcps.findByName(" 服务甲 ").orElseThrow().getEnv());
        assertEquals(42L, users.findSingleton().orElseThrow().getModelId());
        assertEquals(now, new JsonListCodec<>(McpPO.class).read(path("mcp")).getFirst().getCreateTime());
        ModelConfigRepositoryImpl reopened = new ModelConfigRepositoryImpl(path("models").toString());
        assertEquals("模型甲", reopened.findById(42L).orElseThrow().getModelName());
    }

    @Test
    void crudPaginationAndClearingFieldsWork() {
        Long id = models.saveAndReturnId(new ModelConfig(null, "http://localhost", "secret", "甲", "provider", false));
        models.save(new ModelConfig(null, "http://localhost", "other", "乙", null, false));
        assertEquals(2, models.page(1, 1).total());
        assertEquals(1, models.queryByPage(0, 0).getRecords().size());
        assertTrue(models.page(Integer.MAX_VALUE, 10).records().isEmpty());
        ModelConfig config = models.findById(id).orElseThrow();
        config.changeModelName("修改");
        config.changeBaseUrl("http://localhost/new");
        config.changeApiKey("");
        models.updateById(config);
        assertEquals("", models.findById(id).orElseThrow().getApiKey());
        models.delete(config);
        assertFalse(models.findById(id).isPresent());
        assertNotEquals(id, models.saveAndReturnId(new ModelConfig(null, "http://localhost", "", "丙", null, false)));
        assertThrows(IllegalStateException.class, () -> models.updateById(config));
    }

    @Test
    void mcpFiltersAndStructuredFieldsSurviveReload() {
        mcps.save(Mcp.builder().id(2L).name("停用").transport(Mcp.Transport.STDIO).status(0).build());
        mcps.save(Mcp.builder().id(1L).name("启用").transport(Mcp.Transport.STDIO).status(1)
                .command(List.of("node", "路径 有空格.js")).env(Map.of("LANG", "中文")).build());
        assertEquals(List.of(1L), mcps.findEnabled().stream().map(Mcp::getId).toList());
        assertTrue(mcps.findByName("不存在").isEmpty());
        assertEquals(2, mcps.findList(List.of(2L, 1L)).size());
        assertEquals("中文", mcps.findById(1L).orElseThrow().getEnv().get("LANG"));
    }

    /**
     * 客户端容错参数必须原样穿过 JSON 仓储：配过的值要读得回来，null 要真的是 null。
     *
     * <p>这里刻意不用 {@code toDuration(..., DEFAULT)} 那类带缺省值的转换 —— 一旦回落成 20s/60s，
     * 「沿用客户端库默认」就被悄悄换成了某个业务值，老配置的连接行为随之改变。</p>
     */
    @Test
    void mcpClientTuningSurvivesReloadAndCanBeCleared() {
        Mcp tuned = Mcp.builder().id(11L).name("调过的").transport(Mcp.Transport.STREAMABLE_HTTP)
                .url("https://mcp.context7.com/mcp").status(1).build();
        tuned.changeProtocolVersion("2025-11-25");
        tuned.changeAutoHealthCheck(Boolean.FALSE);
        tuned.changeHealthCheckInterval(Duration.ofSeconds(30));
        tuned.changeReconnectInterval(Duration.ofSeconds(5));
        mcps.save(tuned);

        Mcp loaded = mcps.findById(11L).orElseThrow();
        assertEquals("2025-11-25", loaded.getProtocolVersion());
        assertEquals(Boolean.FALSE, loaded.getAutoHealthCheck());
        assertEquals(Duration.ofSeconds(30), loaded.getHealthCheckInterval());
        assertEquals(Duration.ofSeconds(5), loaded.getReconnectInterval());

        // 没配过的服务：四个字段必须都是 null，不得被缺省值填充
        mcps.save(Mcp.builder().id(12L).name("没配的").transport(Mcp.Transport.STREAMABLE_HTTP)
                .url("https://a.example/mcp").status(1).build());
        Mcp plain = mcps.findById(12L).orElseThrow();
        assertNull(plain.getProtocolVersion());
        assertNull(plain.getAutoHealthCheck());
        assertNull(plain.getHealthCheckInterval());
        assertNull(plain.getReconnectInterval());

        // 清空 → 必须真的回到 null，否则用户永远走不回客户端库默认
        loaded.changeProtocolVersion(null);
        loaded.changeAutoHealthCheck(null);
        loaded.changeHealthCheckInterval(null);
        loaded.changeReconnectInterval(null);
        mcps.updateById(loaded);

        Mcp cleared = mcps.findById(11L).orElseThrow();
        assertNull(cleared.getProtocolVersion());
        assertNull(cleared.getAutoHealthCheck());
        assertNull(cleared.getHealthCheckInterval());
        assertNull(cleared.getReconnectInterval());
    }

    @Test
    void userSettingsCanClearNullableFields() {
        UserConfig config = UserConfig.defaultConfig();
        config.changeBypassModel(19L);
        users.save(config);
        UserConfig loaded = users.findSingleton().orElseThrow();
        assertEquals(19L, loaded.getBypassModelId());
        loaded.changeBypassModel(null);
        users.updateById(loaded);
        assertNull(users.findSingleton().orElseThrow().getBypassModelId());
    }

    @Test
    void transactionRollbackAndCommitCoverAllThreeRepositories() throws Exception {
        users.save(UserConfig.defaultConfig());
        models.queryByPage(1, 10);
        mcps.queryByPage(1, 10);
        String previous = Files.readString(path("users"));
        transaction.executeWithoutResult(status -> {
            UserConfig config = users.findSingleton().orElseThrow();
            config.changeModel(5L);
            // 同一事务写多个配置文件必须按路径升序（mcp < models < users）拿锁，否则框架直接报错而不是死锁
            mcps.save(Mcp.builder().id(5L).name("回滚").transport(Mcp.Transport.STDIO).status(1).build());
            models.save(new ModelConfig(null, "http://localhost", "", "rollback", null, false));
            users.updateById(config);
            assertEquals(5L, users.findSingleton().orElseThrow().getModelId());
            status.setRollbackOnly();
        });
        assertEquals(previous, Files.readString(path("users")));
        assertNull(users.findSingleton().orElseThrow().getModelId());
        assertEquals(0, models.page(1, 10).total());
        assertTrue(mcps.findById(5L).isEmpty());
        transaction.executeWithoutResult(status -> {
            UserConfig config = users.findSingleton().orElseThrow();
            config.changeModel(6L);
            users.updateById(config);
            assertNull(new JsonListCodec<>(UserConfigPO.class).read(path("users")).getFirst().getModel().getId());
        });
        assertEquals(6L, users.findSingleton().orElseThrow().getModelId());
    }

    @Test
    void concurrentSavesKeepEveryRecord() throws Exception {
        models.page(1, 10);
        try (ExecutorService executor = Executors.newFixedThreadPool(6)) {
            List<Callable<Long>> operations = new ArrayList<>();
            for (int i = 0; i < 30; i++) {
                int index = i;
                operations.add(() -> transaction.execute(status -> models.saveAndReturnId(
                        new ModelConfig(null, "http://localhost", "", "模型" + index, null, false))));
            }
            List<Future<Long>> futures = executor.invokeAll(operations);
            List<Long> ids = new ArrayList<>();
            for (Future<Long> future : futures) ids.add(future.get());
            assertEquals(30, ids.stream().distinct().count());
            assertEquals(30, models.page(1, 100).total());
        }
    }

    @Test
    void invalidJsonIsNotOverwrittenOrReimported() throws Exception {
        Files.writeString(path("models"), "- [broken");
        assertThrows(IllegalStateException.class, () -> models.page(1, 10));
        assertEquals("- [broken", Files.readString(path("models")));
        Files.writeString(path("models"), "");
        assertThrows(IllegalStateException.class, () -> models.page(1, 10));
        Files.writeString(path("models"), "[]");
        assertEquals(0, models.page(1, 10).total());
    }

    @Test
    void configSerializerDoesNotReplaceApplicationJsonMapper() throws Exception {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(
                JsonConfig.class)) {
            String json = context.getBean(ObjectMapper.class).writeValueAsString(Map.of("id", 42L));
            assertEquals("{\"id\":\"42\"}", json);
            models.save(new ModelConfig(42L, "http://localhost", "", "模型", null, false));
            assertTrue(new ObjectMapper().readTree(Files.readString(path("models"))).get(0).get("id").isIntegralNumber());
        }
    }

    @Test
    void allFourFilesAreStrictJsonArraysAndIgnoreOldYaml() throws Exception {
        Files.writeString(directory.resolve("models.yaml"), "- id: 99\n  modelName: 旧模型\n");
        models.save(new ModelConfig(42L, "http://localhost", "secret", "新模型", null, false));
        mcps.save(Mcp.builder().id(8L).name("服务").transport(Mcp.Transport.STDIO).status(1).build());
        users.save(UserConfig.defaultConfig());
        personalizations.save(Personalization.builder().id(3L).replyStyle(ReplyStylePreset.FRIENDLY.getContent())
                .title("用户").commonAgentName("灵犀").customInstruction("多行\n中文与\"引号\"").build());
        ObjectMapper strictJson = new ObjectMapper();
        for (String name : List.of("models", "mcp", "users", "personalization")) {
            assertTrue(strictJson.readTree(Files.readString(path(name))).isArray(), name);
        }
        assertFalse(models.findById(99L).isPresent());
        assertEquals("- id: 99\n  modelName: 旧模型\n", Files.readString(directory.resolve("models.yaml")));
    }

    @Test
    void personalizationCrudReloadRollbackAndConcurrentWrites() throws Exception {
        Instant created = Instant.parse("2026-10-03T01:02:03Z");
        Personalization original = Personalization.builder().id(3L).replyStyle(ReplyStylePreset.FRIENDLY.getContent())
                .title("用户").commonAgentName("灵犀").customInstruction("指令").createAt(created).build();
        personalizations.save(original);
        PersonalizationRepositoryImpl reopened = new PersonalizationRepositoryImpl( path("personalization").toString());
        Personalization loaded = reopened.findById(3L).orElseThrow();
        assertEquals(ReplyStylePreset.FRIENDLY.getContent(), loaded.getReplyStyle());
        assertEquals(created, loaded.getCreateAt());
        loaded.changeTitle("新称呼");
        reopened.updateById(loaded);
        assertEquals("新称呼", personalizations.findById(3L).orElseThrow().getTitle());
        assertEquals(created, personalizations.findById(3L).orElseThrow().getCreateAt());
        String before = Files.readString(path("personalization"));
        transaction.executeWithoutResult(status -> {
            Personalization model = personalizations.findById(3L).orElseThrow();
            model.changeTitle("回滚称呼");
            personalizations.updateById(model);
            status.setRollbackOnly();
        });
        assertEquals(before, Files.readString(path("personalization")));
        try (ExecutorService executor = Executors.newFixedThreadPool(4)) {
            List<Callable<Void>> operations = new ArrayList<>();
            for (long id = 10; id < 20; id++) {
                long recordId = id;
                operations.add(() -> {
                    personalizations.save(Personalization.builder().id(recordId).build());
                    return null;
                });
            }
            for (Future<Void> future : executor.invokeAll(operations)) future.get();
        }
        assertEquals(11, reopened.queryByPage(1, 100).getTotal());
        personalizations.delete(loaded);
        assertTrue(reopened.findById(3L).isEmpty());
    }

    @Test
    void rejectsYamlSyntaxAndTrailingJsonWithoutReplacingFile() throws Exception {
        for (String invalid : List.of("- id: 42\n  modelName: YAML", "[] {}", "null")) {
            Files.writeString(path("models"), invalid);
            assertThrows(IllegalStateException.class, () -> models.page(1, 10));
            assertEquals(invalid, Files.readString(path("models")));
        }
    }

    @Test
    void workspacePagesNewestFirstAndReturnsLatestPerHostDir() {
        WorkspaceRepositoryImpl workspaces = new WorkspaceRepositoryImpl(path("workspaces").toString());
        Long first = workspaces.saveAndReturnId(new Workspace(null, "旧", "/repo"));
        Long second = workspaces.saveAndReturnId(new Workspace(null, "新", "/repo"));
        assertEquals(List.of(second, first),
                workspaces.queryByPage(1, 10).getRecords().stream().map(Workspace::getId).toList(),
                "列表口径必须是最近登记在前（退休前是 ORDER BY id DESC）");
        assertEquals(List.of(first), workspaces.queryByPage(2, 1).getRecords().stream()
                .map(Workspace::getId).toList());
        assertEquals(2, workspaces.queryByPage(1, 10).getTotal());
        assertEquals("新", workspaces.findByHostDir("/repo").getName(), "同目录多条取最新");
        assertNull(workspaces.findByHostDir("/nowhere"));
        assertEquals(2, workspaces.findAll().size());
        assertEquals(2, workspaces.findByIds(List.of(first, second)).size());
    }

    @Test
    void agentDelegatableFilterAndLargeTextSurviveReload() {
        AgentRepositoryImpl agents = new AgentRepositoryImpl(new ObjectMapper(), path("agents").toString());
        agents.save(Agent.builder().name("可委派").toolList(List.of("read_file", "write_file"))
                .prompt("你是子代理").delegatable(true).status(1)
                .kind(AgentKind.SYSTEM).builtinKey("browser-control").reasoningEffort("low").build());
        agents.save(Agent.builder().name("不可委派").toolList(List.of()).prompt("普通人设").delegatable(false).build());
        // 禁用的 Agent 必须撤出可委派池：否则用户禁用了它，委派目录里还看得到。
        agents.save(Agent.builder().name("已禁用").toolList(List.of()).prompt("禁用了").delegatable(true)
                .status(0).build());
        assertEquals(List.of("可委派"), agents.findDelegatable().stream().map(Agent::getName).toList());
        AgentRepositoryImpl reopened = new AgentRepositoryImpl(new ObjectMapper(), path("agents").toString());
        Agent reloaded = reopened.findById(agents.findDelegatable().iterator().next().getId()).orElseThrow();
        assertEquals(List.of("read_file", "write_file"), reloaded.getToolList());
        assertEquals("你是子代理", reloaded.getPrompt());
        assertTrue(reloaded.isDelegatable());
        assertEquals("browser-control", reloaded.getBuiltinKey());
        assertEquals("low", reloaded.getReasoningEffort(), "内置档位必须原样往返，否则重启后被静默降级");
    }

    @Test
    void agentRepositoryRejectsMissingOrInvalidKind() throws Exception {
        Files.writeString(path("agents-missing-kind"), """
                [{"id":1,"name":"缺少分类","prompt":""}]
                """);
        AgentRepositoryImpl missingKind = new AgentRepositoryImpl(new ObjectMapper(), path("agents-missing-kind").toString());
        IllegalStateException missing = assertThrows(IllegalStateException.class, () -> missingKind.findById(1L));
        assertTrue(missing.getMessage().contains("缺少 kind"), "普通记录也不能带缺省分类：必须失败在字段缺失");

        Files.writeString(path("agents-invalid-kind"), """
                [{"id":2,"name":"非法分类","kind":"nope","prompt":""}]
                """);
        AgentRepositoryImpl invalidKind = new AgentRepositoryImpl(new ObjectMapper(), path("agents-invalid-kind").toString());
        IllegalStateException invalid = assertThrows(IllegalStateException.class, () -> invalidKind.findById(2L));
        assertTrue(invalid.getMessage().contains("非法"), "非法取值与缺失属同一类记录损坏，必须同一异常类型");

        Files.writeString(path("agents-mismatched-kind"), """
                [{"id":3,"name":"默认智能体","kind":"CUSTOM","builtinKey":"default","prompt":""}]
                """);
        AgentRepositoryImpl mismatched = new AgentRepositoryImpl(new ObjectMapper(), path("agents-mismatched-kind").toString());
        IllegalStateException contradictory = assertThrows(IllegalStateException.class, () -> mismatched.findById(3L));
        assertTrue(contradictory.getMessage().contains("builtinKey"), "矛盾态必须由分类与主键一致性判据拒绝");
    }

    @Test
    void legacyModelRowsCarryingARemovedEffortKeyStillLoad() throws Exception {
        // 模型行不再保存档位，老 models.json 里的残留键必须被忽略：读不出来等于整份模型配置丢失。
        ModelConfigPO po = new JsonConfig().objectMapper().readValue(
                "{\"id\":1,\"baseUrl\":\"https://example.invalid\",\"modelName\":\"m\",\"reasoningEffort\":\"high\"}",
                ModelConfigPO.class);
        assertEquals("m", po.getModelName());
    }

    @Test
    void teamMembersAndTimestampsSurviveReload() {
        TeamRepositoryImpl teams = new TeamRepositoryImpl(path("teams").toString());
        teams.save(Team.builder().name("核心团队").commanderAgentId(1L)
                .members(List.of(new TeamMember(1L, "交付总监"), new TeamMember(2L, null), new TeamMember(3L, "QA 工程师")))
                .description("desc").build());
        TeamRepositoryImpl reopened = new TeamRepositoryImpl(path("teams").toString());
        Team reloaded = reopened.findById(teams.queryByPage(1, 10).getRecords().getFirst().getId()).orElseThrow();
        assertEquals(List.of(1L, 2L, 3L), reloaded.getMembers().stream().map(TeamMember::agentId).toList());
        assertEquals("QA 工程师", reloaded.getMembers().get(2).responsibility());
        assertNull(reloaded.getMembers().get(1).responsibility(), "空白责任归一为 null，不落成空串");
        assertEquals(1L, reloaded.getCommanderAgentId());
        assertNotNull(reloaded.getCreateAt());
    }

    @Test
    void firstMigrationIsDiscardedOnRollbackAndReadOnlyRejectsWrites() {
        transaction.executeWithoutResult(status -> {
            models.save(new ModelConfig(null, "http://localhost", "", "取消", null, false));
            status.setRollbackOnly();
        });
        assertFalse(Files.exists(path("models")));
        TransactionTemplate readOnly = new TransactionTemplate(new DataSourceTransactionManager(database));
        readOnly.setReadOnly(true);
        assertThrows(IllegalStateException.class, () -> readOnly.executeWithoutResult(status ->
                models.save(new ModelConfig(null, "http://localhost", "", "禁止", null, false))));
    }

    @Test
    void agentModelBatchChangeIsAtomicAndRejectsExternalOrMissing() {
        AgentRepositoryImpl agents = new AgentRepositoryImpl(new ObjectMapper(), path("agents").toString());
        Long first = agents.saveReturningId(Agent.builder().name("甲").toolList(List.of()).prompt("").build());
        Long second = agents.saveReturningId(Agent.builder().name("乙").toolList(List.of()).prompt("").build());
        Long external = agents.saveReturningId(Agent.builder().name("外部").toolList(List.of()).prompt("")
                .kind(AgentKind.EXTERNAL).externalPeerKey("peer-1").build());

        assertEquals(2, agents.changeModel(List.of(first, second), 42L).size());
        assertEquals(42L, agents.findById(first).orElseThrow().getModelId());
        assertEquals(42L, agents.findById(second).orElseThrow().getModelId());

        assertThrows(ClientException.class, () -> agents.changeModel(List.of(first, -1L), 77L));
        assertThrows(ClientException.class, () -> agents.changeModel(List.of(first, external), 77L));
        assertEquals(42L, agents.findById(first).orElseThrow().getModelId(), "任一条不满足就整体失败，不得写半个批次");
    }

    @Test
    void modelBatchInsertSkipsOnlySameProviderSamePurposeDuplicates() {
        seed(path("models"), ModelConfigPO.class, List.of(ModelConfigPO.builder().id(41L).modelName("same")
                .providerConfigId(7L).capability(ModelCapability.CHAT).build()));
        List<String> skipped = models.saveMissing(List.of(
                modelCandidate(7L, "same", ModelCapability.CHAT),
                modelCandidate(7L, "same", ModelCapability.AUDIO_SPEECH),
                modelCandidate(8L, "same", ModelCapability.CHAT)));
        assertEquals(List.of("same"), skipped);
        assertEquals(3, models.page(1, 10).total());
    }

    @Test
    void personalizationCurrentCreatesOnceAndModifyMergesSequentialChanges() {
        Supplier<Personalization> initial = () -> Personalization.builder().id(1L).title("初").build();
        Personalization first = personalizations.current(1L, initial);
        assertEquals(first.getId(), personalizations.current(1L, initial).getId());
        assertEquals(1, personalizations.queryByPage(1, 10).getTotal());
        personalizations.modify(1L, model -> model.changeTitle("改"));
        personalizations.modify(1L, model -> model.changeCommonAgentName("灵犀"));
        Personalization merged = personalizations.findById(1L).orElseThrow();
        assertEquals("改", merged.getTitle());
        assertEquals("灵犀", merged.getCommonAgentName());
        assertTrue(personalizations.modify(99L, model -> model.changeTitle("无此记录")).isEmpty());
    }

    private static ModelConfig modelCandidate(long providerConfigId, String name, ModelCapability capability) {
        ModelConfig model = new ModelConfig();
        model.changeModelName(name);
        model.changeProviderConfigId(providerConfigId);
        model.changeCapability(capability);
        return model;
    }
}
