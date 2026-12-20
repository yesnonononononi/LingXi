package com.summit.dp.user_configs;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.dp.shared.model.ReasoningEffort;
import com.summit.dp.shared.model.WorkspaceType;
import com.summit.dp.user_configs.application.policy.AgentPermissionMode;
import com.summit.dp.user_configs.domain.model.UserConfig;
import com.summit.dp.user_configs.domain.repository.UserConfigRepository;
import com.summit.dp.user_configs.infrastructure.fs.SettingsLegacyAgentDefault;
import com.summit.dp.user_configs.infrastructure.fs.SettingsLegacyAgentDefault.LegacyAgentDefault;
import com.summit.dp.user_configs.infrastructure.repository.UserConfigRepositoryImpl;
import com.summit.dp.workflow.infrastructure.config.JsonConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 设置文件按模块嵌套的读写口径：嵌套字段必须逐项落到领域模型，未知键（含已退场的旧键）
 * 一律忽略，回写后这些键自然消失。
 *
 * <p>另有旧版全局默认 Agent（{@code agentId}）的只读入口：它是启动期一次性迁移的唯一输入，
 * 判据就是「文件里还有没有这个键」。</p>
 */
class SettingsLegacyKeysToleranceTest {

    /** 19 位雪花 id 必须原样往返，不能被精度截断。 */
    private static final long MODEL_ID = 2120720297891090434L;

    @TempDir
    Path directory;

    private Path settingsFile() {
        return directory.resolve("settings.json");
    }

    private void writeSettings(String json) throws IOException {
        Files.writeString(settingsFile(), json);
    }

    private SettingsLegacyAgentDefault reader() {
        return new SettingsLegacyAgentDefault(settingsFile().toString(), new JsonConfig().objectMapper());
    }

    @Test
    @DisplayName("嵌套布局：各分组字段逐项读出，19 位标识原样往返")
    void nestedGroupsMapToDomain() throws IOException {
        writeSettings("""
                [{"id":1,"status":1,
                  "workspace":{"type":"local"},
                  "security":{"permissionMode":"FULL_ACCESS"},
                  "model":{"id":"2120720297891090434","maxTokens":102400,"reasoningEffort":"high",
                           "contextWindow":"512k","streamChat":false,
                           "retry":{"maxRetries":9,"maxDelayMs":15000}},
                  "bypass":{"modelId":"2120720297891090434","compaction":true,"prediction":false,
                            "sessionNaming":true,"memoryDistill":true},
                  "media":{"image":{"modelId":"7","maxCalls":10},
                           "speech":{"modelId":"8"},"transcription":{"modelId":"9"}},
                  "team":{"maxSize":15,"subAgentMode":true},
                  "plan":{"maxReminders":10},
                  "memory":{"wikiMaxEntries":30,"wikiMaxTokens":6000},
                  "ui":{"theme":"LIGHT","fontScale":"LARGE"},
                  "storage":{"dataDir":"D:/data","skillDir":"D:/skill"},
                  "plugin":{"prefsJson":"{\\"active\\":{}}"}}]
                """);
        UserConfig loaded = new UserConfigRepositoryImpl(settingsFile().toString()).findSingleton().orElseThrow();

        assertEquals(WorkspaceType.LOCAL, loaded.getWorkSpaceConfig().type());
        assertEquals(AgentPermissionMode.FULL_ACCESS, loaded.getPermissionMode());
        assertEquals(MODEL_ID, loaded.getModelId(), "19 位标识不得被精度截断");
        assertEquals(102400, loaded.getMaxTokens());
        assertEquals(ReasoningEffort.HIGH, loaded.getReasoningEffort());
        assertEquals("512k", loaded.getContextWindow().getValue());
        assertFalse(loaded.resolveStreamChat());
        assertEquals(9, loaded.resolveModelMaxRetries());
        assertEquals(15000, loaded.resolveModelMaxRetryDelayMs());
        assertEquals(MODEL_ID, loaded.getBypassModelId());
        assertTrue(loaded.resolveBypassEnabled(com.summit.dp.user_configs.domain.model.BypassFeature.COMPACTION));
        assertFalse(loaded.resolveBypassEnabled(com.summit.dp.user_configs.domain.model.BypassFeature.PREDICTION));
        assertTrue(loaded.resolveAutoMemoryDistill());
        assertEquals(7L, loaded.getImageModelId());
        assertEquals(10, loaded.getImageGenerationMaxCalls());
        assertEquals(8L, loaded.getSpeechModelId());
        assertEquals(9L, loaded.getTranscriptionModelId());
        assertEquals(15, loaded.getTeamSize());
        assertTrue(loaded.resolveSubAgentMode());
        assertEquals(10, loaded.getPlanMaxReminders());
        assertEquals(30, loaded.getWikiMaxEntries());
        assertEquals(6000, loaded.getWikiMaxTokens());
        assertEquals(UserConfig.RenderTheme.LIGHT, loaded.getRenderTheme());
        assertEquals(UserConfig.FontScale.LARGE, loaded.resolveFontScale());
        assertEquals("D:/data", loaded.getDataDir());
        assertEquals("D:/skill", loaded.getSkillDir());
        assertEquals("{\"active\":{}}", loaded.getPluginPrefsJson());
    }

    @Test
    @DisplayName("未知键与已退场旧键：忽略即可，其余嵌套字段照常读出")
    void unknownKeysAreIgnored() throws IOException {
        writeSettings("""
                [{"id":1,"agentId":"987654321","accessMode":"OUT_OF_WORKSPACE",
                  "commandApprovalPolicy":null,"不存在的键":1,
                  "security":{"permissionMode":"DELEGATED_APPROVAL"},
                  "model":{"id":"7","futureField":"x"}}]
                """);
        UserConfig loaded = new UserConfigRepositoryImpl(settingsFile().toString()).findSingleton().orElseThrow();

        assertEquals(AgentPermissionMode.DELEGATED_APPROVAL, loaded.getPermissionMode());
        assertEquals(7L, loaded.getModelId());
    }

    @Test
    @DisplayName("经仓储重写：文件是新嵌套布局，未知键消失，设置原样保留")
    void rewritingWritesNestedLayoutOnly() throws IOException {
        writeSettings("""
                [{"id":1,"agentId":"987654321","status":1,
                  "security":{"permissionMode":"DELEGATED_APPROVAL"},
                  "model":{"id":"2120720297891090434","reasoningEffort":"medium"},
                  "team":{"maxSize":15}}]
                """);
        UserConfigRepositoryImpl users = new UserConfigRepositoryImpl(settingsFile().toString());
        UserConfig current = users.findSingleton().orElseThrow();

        users.updateById(current);

        String rewritten = Files.readString(settingsFile());
        assertFalse(rewritten.contains("agentId"), "已退场的旧键必须随重写消失");
        JsonNode record = new ObjectMapper().readTree(rewritten).get(0);
        assertEquals("2120720297891090434", record.path("model").path("id").asText(),
                "19 位模型标识必须原样保留（不得被精度截断）");
        assertEquals("DELEGATED_APPROVAL", record.path("security").path("permissionMode").asText(),
                "档位是全局设置，重写后照旧在");
        assertEquals("medium", record.path("model").path("reasoningEffort").asText(), "思考强度必须原样保留");
        assertEquals(15, record.path("team").path("maxSize").asInt(), "其它设置必须原样保留");
        assertFalse(record.has("modelId"), "顶层不再平铺旧扁平键");
        assertFalse(record.has("teamSize"), "顶层不再平铺旧扁平键");
        Optional<UserConfig> reloaded = users.findSingleton();
        assertTrue(reloaded.isPresent());
        assertEquals(MODEL_ID, reloaded.get().getModelId());
        assertEquals(AgentPermissionMode.DELEGATED_APPROVAL, reloaded.get().getPermissionMode());
        assertEquals(ReasoningEffort.MEDIUM, reloaded.get().getReasoningEffort());
    }

    @Test
    @DisplayName("旧 agentId 键还在：读取器报出该值，作为迁移的唯一输入")
    void legacyAgentReaderReportsTheKeyValue() throws IOException {
        writeSettings("""
                [{"id":1,"agentId":"987654321","security":{"permissionMode":"FULL_ACCESS"},"model":{"id":"7"}}]
                """);

        LegacyAgentDefault legacy = reader().read().orElseThrow();

        assertEquals(987654321L, legacy.agentId());
    }

    @Test
    @DisplayName("键值为空也算「还在」：同样需要被重写掉，否则每次启动都会重试")
    void nullAgentKeyIsStillPending() throws IOException {
        writeSettings("""
                [{"id":1,"agentId":null,"model":{"id":"7"}}]
                """);

        assertNull(reader().read().orElseThrow().agentId(), "没选过 Agent 就是空值");
    }

    @Test
    @DisplayName("旧键不在：判为已迁完（再次启动零 DB IO 的判据）")
    void absentKeysMeanAlreadyConsumed() throws IOException {
        writeSettings("""
                [{"id":1,"model":{"id":"7"},"team":{"maxSize":10}}]
                """);

        assertTrue(reader().read().isEmpty());
    }
}
