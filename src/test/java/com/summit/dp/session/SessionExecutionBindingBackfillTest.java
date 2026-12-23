package com.summit.dp.session;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.dp.agent.domain.model.Agent;
import com.summit.dp.agent.domain.repository.AgentRepository;
import com.summit.dp.session.application.service.SessionExecutionBindingBackfill;
import com.summit.dp.session.infrastructure.persistence.mapper.SessionMapper;
import com.summit.dp.session.infrastructure.persistence.po.SessionPO;
import com.summit.dp.session.infrastructure.persistence.repository.SessionRepositoryImpl;
import com.summit.dp.shared.persistence.MyBatisTypeHandlers;
import com.summit.dp.shared.support.H2TestDatabase;
import com.summit.dp.turn.domain.model.SubmitMode;
import com.summit.dp.user_configs.domain.model.UserConfig;
import com.summit.dp.user_configs.domain.repository.UserConfigRepository;
import com.summit.dp.user_configs.infrastructure.fs.SettingsLegacyAgentDefault;
import com.summit.dp.user_configs.infrastructure.repository.UserConfigRepositoryImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.boot.context.event.ApplicationReadyEvent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

/**
 * 存量会话执行体的一次性启动期迁移：搬运、幂等、列谓词、失败重试。
 *
 * <p>每条判据都落到真实的 H2 行与真实的 settings.json 文件上：迁移的价值就是「老会话昨天
 * 用哪个 Agent，升级后照样用哪个」，只看内存对象或只看文件都验不出「搬错行」与「键没被消费」。</p>
 *
 * <p>权限档位已收敛到 Agent 记录：迁移只碰 {@code agentId}，设置文件里已退场的
 * {@code security} 分组不参与迁移，随重写自然消失。</p>
 */
class SessionExecutionBindingBackfillTest {

    private static final long SESSION_ID = 21L;
    private static final long LEGACY_AGENT_ID = 7L;

    @TempDir
    Path directory;

    private H2TestDatabase database;
    private SessionMapper mapper;
    private SessionRepositoryImpl repository;
    private AgentRepository agentRepository;
    private UserConfigRepositoryImpl userConfigs;

    @BeforeEach
    void setup() throws Exception {
        database = H2TestDatabase.create("SessionExecutionBindingBackfillTest");
        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        MyBatisTypeHandlers.registerAll(configuration);
        configuration.addMapper(SessionMapper.class);
        MybatisSqlSessionFactoryBean factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(database);
        factory.setConfiguration(configuration);
        SqlSessionTemplate sql = H2TestDatabase.sqlSession(factory.getObject());
        mapper = sql.getMapper(SessionMapper.class);

        repository = new SessionRepositoryImpl(mapper);
        agentRepository = mock(AgentRepository.class);
        when(agentRepository.findById(anyLong())).thenReturn(Optional.empty());
        userConfigs = new UserConfigRepositoryImpl(settingsFile().toString());
    }

    @AfterEach
    void shutdown() {
        database.shutdown();
    }

    private Path settingsFile() {
        return directory.resolve("settings.json");
    }

    /** 造一份带旧 {@code agentId} 键的设置文件；{@code model.id} 用 19 位雪花 id 钉住「不得被改写」。 */
    private void writeLegacySettings(String agentId) throws IOException {
        Files.writeString(settingsFile(), """
                [{"id":1,"status":1,"agentId":%s,
                  "workspace":{"type":"local"},
                  "security":{"permissionMode":"FULL_ACCESS"},
                  "model":{"id":"2120720297891090434","reasoningEffort":"medium"},
                  "team":{"maxSize":15}}]
                """.formatted(agentId));
    }

    private SettingsLegacyAgentDefault legacyReader() {
        return new SettingsLegacyAgentDefault(settingsFile().toString(), new ObjectMapper());
    }

    private SessionExecutionBindingBackfill listener(UserConfigRepository settings) {
        return new SessionExecutionBindingBackfill(legacyReader(), agentRepository, repository, settings);
    }

    private SessionExecutionBindingBackfill listener() {
        return listener(userConfigs);
    }

    /** 启动事件：监听器不读事件字段，给一个实例即可。 */
    private static ApplicationReadyEvent readyEvent() {
        return mock(ApplicationReadyEvent.class);
    }

    /** 只写必填列：模拟旧库补列后取列默认值的存量行。 */
    private void insertBareSession(long id) {
        Instant createdAt = Instant.parse("2026-10-01T00:00:00Z");
        mapper.insert(SessionPO.builder().id(id).name("迁移测试").rootSessionId(0L)
                .createTime(createdAt).lastActivityTime(createdAt).build());
    }

    private void existingAgent(long agentId) {
        when(agentRepository.findById(agentId)).thenReturn(Optional.of(mock(Agent.class)));
    }

    @Test
    @DisplayName("旧 agentId 键在：全库空列被填上，该键与档位旧键从 settings.json 消失，其它设置原样保留")
    void fillsEveryEmptyColumnThenConsumesTheLegacyKey() throws IOException {
        existingAgent(LEGACY_AGENT_ID);
        writeLegacySettings("7");
        insertBareSession(SESSION_ID);
        insertBareSession(SESSION_ID + 1);

        listener().onApplicationEvent(readyEvent());

        for (long id : new long[] {SESSION_ID, SESSION_ID + 1}) {
            SessionPO stored = mapper.selectById(id);
            assertEquals(Long.valueOf(LEGACY_AGENT_ID), stored.getExecutorAgentId(), "旧默认 Agent 必须进会话行");
            assertEquals(SubmitMode.AUTO.name(), stored.getSubmitMode(), "发送意图不在迁移范围里");
        }
        String rewritten = Files.readString(settingsFile());
        assertFalse(rewritten.contains("agentId"), "旧 Agent 键必须被消费掉");
        JsonNode record = new ObjectMapper().readTree(rewritten).get(0);
        assertTrue(record.path("security").isMissingNode(),
                "权限档位已收敛到 Agent 记录，设置文件里的旧全局分组随重写消失");
        assertEquals("2120720297891090434", record.path("model").path("id").asText(),
                "19 位模型标识不得被改写");
        assertEquals(15, record.path("team").path("maxSize").asInt(), "其它设置必须原样保留");
        assertTrue(legacyReader().read().isEmpty(), "迁移完成判据：旧键不再出现");
    }

    @Test
    @DisplayName("再次启动：键已不在，一次数据库 IO 都不发生（此后新建的会话保持空绑定）")
    void secondRunDoesNothingOnceKeyIsGone() throws IOException {
        existingAgent(LEGACY_AGENT_ID);
        writeLegacySettings("7");
        insertBareSession(SESSION_ID);
        SessionRepositoryImpl watched = spy(repository);
        SessionExecutionBindingBackfill backfill =
                new SessionExecutionBindingBackfill(legacyReader(), agentRepository, watched, userConfigs);

        backfill.onApplicationEvent(readyEvent());
        insertBareSession(SESSION_ID + 2);
        backfill.onApplicationEvent(readyEvent());

        verify(watched, times(1)).backfillExecutorAgent(any());
        SessionPO later = mapper.selectById(SESSION_ID + 2);
        assertNull(later.getExecutorAgentId(), "第二次启动不得再动任何会话");
    }

    @Test
    @DisplayName("列谓词：已经填过的行不被二次赋值（用户手选过的执行体不被冲掉）")
    void alreadyFilledColumnsAreNotOverwritten() throws IOException {
        existingAgent(LEGACY_AGENT_ID);
        writeLegacySettings("7");
        insertBareSession(SESSION_ID);
        SessionPO filled = mapper.selectById(SESSION_ID);
        filled.setExecutorAgentId(9L);
        mapper.updateById(filled);
        insertBareSession(SESSION_ID + 1);

        listener().onApplicationEvent(readyEvent());

        SessionPO untouched = mapper.selectById(SESSION_ID);
        assertEquals(Long.valueOf(9L), untouched.getExecutorAgentId(), "已绑定执行体的会话不得被旧全局值覆盖");
        SessionPO filledNow = mapper.selectById(SESSION_ID + 1);
        assertEquals(Long.valueOf(LEGACY_AGENT_ID), filledNow.getExecutorAgentId(), "空列照常被填");
    }

    @Test
    @DisplayName("写文件失败：旧键留在原处，已填的库值保留，下次启动重试只补第一步")
    void settingsWriteFailureKeepsKeysAndRetriesWithoutOverwriting() throws IOException {
        existingAgent(LEGACY_AGENT_ID);
        writeLegacySettings("7");
        insertBareSession(SESSION_ID);
        UserConfigRepository broken = mock(UserConfigRepository.class);
        when(broken.findSingleton()).thenReturn(Optional.of(mock(UserConfig.class)));
        doThrow(new IllegalStateException("设置文件写不进去")).when(broken).updateById(any());

        assertDoesNotThrow(() -> listener(broken).onApplicationEvent(readyEvent()),
                "迁移失败按设计不抛出，否则应用起不来");
        assertEquals(Long.valueOf(LEGACY_AGENT_ID),
                mapper.selectById(SESSION_ID).getExecutorAgentId(), "库里的回填已生效");
        assertFalse(legacyReader().read().isEmpty(), "键没被清掉，下次启动仍是待迁移状态");

        // 用户在失败窗口里自己换过这个会话的执行体：重试只填空列，不得冲掉他的选择。
        SessionPO chosen = mapper.selectById(SESSION_ID);
        chosen.setExecutorAgentId(9L);
        mapper.updateById(chosen);

        listener().onApplicationEvent(readyEvent());

        assertEquals(Long.valueOf(9L), mapper.selectById(SESSION_ID).getExecutorAgentId(),
                "重试不得覆盖已经填好的列");
        assertTrue(legacyReader().read().isEmpty(), "重试成功后键才消失");
    }

    @Test
    @DisplayName("旧默认 Agent 已删：不写入（留 NULL 等于无 Agent），键照样消费掉")
    void deletedAgentIsNotWritten() throws IOException {
        writeLegacySettings("7");
        insertBareSession(SESSION_ID);

        listener().onApplicationEvent(readyEvent());

        SessionPO stored = mapper.selectById(SESSION_ID);
        assertNull(stored.getExecutorAgentId(), "已删的 Agent 写进会话只会让会话一开口就报错");
        assertTrue(legacyReader().read().isEmpty(), "Agent 已删没有可重试的东西，键必须消费掉");
    }

    @Test
    @DisplayName("旧键为 null（没选过 Agent）：会话保持无 Agent，键照样消费掉")
    void nullLegacyAgentKeyKeepsSessionsWithoutAgent() throws IOException {
        writeLegacySettings("null");
        insertBareSession(SESSION_ID);

        listener().onApplicationEvent(readyEvent());

        assertNull(mapper.selectById(SESSION_ID).getExecutorAgentId(), "没选过就保持「无 Agent」");
        assertTrue(legacyReader().read().isEmpty(), "null 旧键同样要被消费，否则每次启动都会重试");
    }
}
