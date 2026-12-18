package com.summit.dp.user_configs;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.dp.shared.model.ReasoningEffort;
import com.summit.dp.user_configs.application.policy.AgentPermissionMode;
import com.summit.dp.user_configs.domain.model.UserConfig;
import com.summit.dp.user_configs.domain.repository.UserConfigRepository;
import com.summit.dp.user_configs.infrastructure.fs.SettingsLegacyExecutionDefaults;
import com.summit.dp.user_configs.infrastructure.fs.SettingsLegacyExecutionDefaults.LegacyExecutionDefaults;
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
 * 旧键容错与旧值读取：{@code settings.json} 里还留着已删的 {@code agentId}/{@code permissionMode}
 * 时，其它设置必须照常读出来（读不出来等于用户整份配置丢失）。
 *
 * <p>同一份文件还同时是迁移的输入：两个旧键值的解析规则（含旧双字段推导、不可选档归一）
 * 在这里钉住，迁移只负责把读到的值搬进会话行、再把两个键消费掉。</p>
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

    private SettingsLegacyExecutionDefaults reader() {
        return new SettingsLegacyExecutionDefaults(settingsFile().toString(), new JsonConfig().objectMapper());
    }

    @Test
    @DisplayName("带两个旧键的 settings.json：其它设置照常读出，模型与思考强度完好")
    void legacyKeysAreIgnoredWhileOtherSettingsSurvive() throws IOException {
        writeSettings("""
                [{"id":1,"workspaceType":"local","permissionMode":"FULL_ACCESS","commandApprovalPolicy":null,
                  "accessMode":null,"agentId":"987654321","modelId":"2120720297891090434","maxTokens":102400,
                  "reasoningEffort":"high","renderTheme":"LIGHT","fontScale":"LARGE","teamSize":15,
                  "streamChat":false,"status":1}]
                """);
        UserConfigRepository users = new UserConfigRepositoryImpl(settingsFile().toString());

        UserConfig loaded = users.findSingleton().orElseThrow();

        assertEquals(MODEL_ID, loaded.getModelId(), "19 位标识不得被精度截断");
        assertEquals(ReasoningEffort.HIGH, loaded.getReasoningEffort());
        assertEquals(102400, loaded.getMaxTokens());
        assertEquals(UserConfig.FontScale.LARGE, loaded.resolveFontScale());
        assertEquals(15, loaded.getTeamSize());
        assertFalse(loaded.resolveStreamChat());
    }

    @Test
    @DisplayName("旧键还在：读取器报出两个旧值与档位，供迁移写进会话行")
    void legacyDefaultsReaderReportsBothValues() throws IOException {
        writeSettings("""
                [{"id":1,"agentId":"987654321","permissionMode":"FULL_ACCESS","modelId":"7"}]
                """);

        LegacyExecutionDefaults defaults = reader().read().orElseThrow();

        assertEquals(987654321L, defaults.agentId());
        assertEquals(AgentPermissionMode.FULL_ACCESS, defaults.permissionMode());
    }

    @Test
    @DisplayName("档位键缺失时按旧双字段推导；标识键缺失即「没有 Agent」")
    void derivesModeFromLegacyDoubleFields() throws IOException {
        writeSettings("""
                [{"id":1,"agentId":null,"permissionMode":null,"accessMode":"OUT_OF_WORKSPACE",
                  "modelId":"7"}]
                """);
        assertEquals(AgentPermissionMode.FULL_ACCESS, reader().read().orElseThrow().permissionMode());
        assertNull(reader().read().orElseThrow().agentId(), "没选过 Agent 就保持「无 Agent」");

        writeSettings("""
                [{"id":1,"agentId":null,"permissionMode":null,"commandApprovalPolicy":"DANGEROUS_BLOCK"}]
                """);
        assertEquals(AgentPermissionMode.DELEGATED_APPROVAL, reader().read().orElseThrow().permissionMode());

        writeSettings("""
                [{"id":1,"agentId":null,"permissionMode":null,"accessMode":null,"commandApprovalPolicy":null}]
                """);
        LegacyExecutionDefaults fallback = reader().read().orElseThrow();
        assertEquals(AgentPermissionMode.DEFAULT, fallback.permissionMode(), "什么都推不出来就取默认档");
        assertNull(fallback.agentId());
    }

    @Test
    @DisplayName("历史不可选档位（只读审阅）不写进会话：归一为默认档")
    void nonSelectableModeNormalizesToDefault() throws IOException {
        writeSettings("""
                [{"id":1,"agentId":5,"permissionMode":"READ_ONLY_REVIEW"}]
                """);

        LegacyExecutionDefaults defaults = reader().read().orElseThrow();

        assertEquals(AgentPermissionMode.DEFAULT, defaults.permissionMode());
        assertEquals(5L, defaults.agentId());
    }

    @Test
    @DisplayName("两个旧键都不在：判为已迁完（再次启动零 DB IO 的判据）")
    void absentKeysMeanAlreadyConsumed() throws IOException {
        writeSettings("""
                [{"id":1,"modelId":"7","teamSize":10}]
                """);

        assertTrue(reader().read().isEmpty());
    }

    @Test
    @DisplayName("经仓储重写设置：只丢两个旧键，其它键与 19 位标识原样保留")
    void rewritingSettingsThroughRepositoryDropsOnlyLegacyKeys() throws IOException {
        writeSettings("""
                [{"id":1,"workspaceType":"local","permissionMode":"FULL_ACCESS","agentId":"987654321",
                  "modelId":"2120720297891090434","reasoningEffort":"medium","teamSize":15,"status":1}]
                """);
        UserConfigRepositoryImpl users = new UserConfigRepositoryImpl(settingsFile().toString());
        UserConfig current = users.findSingleton().orElseThrow();

        users.updateById(current);

        String rewritten = Files.readString(settingsFile());
        assertFalse(rewritten.contains("permissionMode"), "旧档位键必须随重写消失");
        assertFalse(rewritten.contains("agentId"), "旧 Agent 键必须随重写消失");
        JsonNode record = new ObjectMapper().readTree(rewritten).get(0);
        assertEquals("2120720297891090434", record.path("modelId").asText(),
                "19 位模型标识必须原样保留（不得被精度截断）");
        assertEquals("medium", record.path("reasoningEffort").asText(), "思考强度必须原样保留");
        assertEquals(15, record.path("teamSize").asInt(), "其它设置必须原样保留");
        assertTrue(reader().read().isEmpty(), "重写之后旧键不再出现");
        Optional<UserConfig> reloaded = users.findSingleton();
        assertTrue(reloaded.isPresent());
        assertEquals(MODEL_ID, reloaded.get().getModelId());
        assertEquals(ReasoningEffort.MEDIUM, reloaded.get().getReasoningEffort());
    }
}
