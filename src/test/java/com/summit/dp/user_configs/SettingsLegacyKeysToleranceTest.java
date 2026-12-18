package com.summit.dp.user_configs;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.dp.shared.model.ReasoningEffort;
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
 * 旧键容错与旧值读取：{@code settings.json} 里还留着已删的 {@code agentId} 键时，
 * 其它设置与权限档位必须照常读出来（读不出来等于用户整份配置丢失）。
 *
 * <p>审批档位是全局一等字段（{@code permissionMode}），没有 {@code permissionMode} 的历史文件
 * 由旧的 {@code accessMode} / {@code commandApprovalPolicy} 双字段推导；{@code agentId}
 * 是迁移的唯一输入键，只读它是否还在。</p>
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
    @DisplayName("带旧 agentId 键的 settings.json：其它设置照常读出，模型与思考强度完好")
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
        assertEquals(AgentPermissionMode.FULL_ACCESS, loaded.getPermissionMode());
        assertEquals(ReasoningEffort.HIGH, loaded.getReasoningEffort());
        assertEquals(102400, loaded.getMaxTokens());
        assertEquals(UserConfig.FontScale.LARGE, loaded.resolveFontScale());
        assertEquals(15, loaded.getTeamSize());
        assertFalse(loaded.resolveStreamChat());
    }

    @Test
    @DisplayName("没有 permissionMode 的历史文件：按旧双字段推导档位，什么都推不出来取默认档")
    void legacyDoubleFieldsDerivePermissionMode() throws IOException {
        writeSettings("""
                [{"id":1,"accessMode":"OUT_OF_WORKSPACE","commandApprovalPolicy":null,"modelId":"7"}]
                """);
        assertEquals(AgentPermissionMode.FULL_ACCESS,
                new UserConfigRepositoryImpl(settingsFile().toString()).findSingleton().orElseThrow().getPermissionMode());

        writeSettings("""
                [{"id":1,"accessMode":null,"commandApprovalPolicy":"DANGEROUS_BLOCK"}]
                """);
        assertEquals(AgentPermissionMode.DELEGATED_APPROVAL,
                new UserConfigRepositoryImpl(settingsFile().toString()).findSingleton().orElseThrow().getPermissionMode());

        writeSettings("""
                [{"id":1,"accessMode":null,"commandApprovalPolicy":null}]
                """);
        assertEquals(AgentPermissionMode.DEFAULT,
                new UserConfigRepositoryImpl(settingsFile().toString()).findSingleton().orElseThrow().getPermissionMode());
    }

    @Test
    @DisplayName("旧 agentId 键还在：读取器报出该值，作为迁移的唯一输入")
    void legacyAgentReaderReportsTheKeyValue() throws IOException {
        writeSettings("""
                [{"id":1,"agentId":"987654321","permissionMode":"FULL_ACCESS","modelId":"7"}]
                """);

        LegacyAgentDefault legacy = reader().read().orElseThrow();

        assertEquals(987654321L, legacy.agentId());
    }

    @Test
    @DisplayName("键值为空也算「还在」：同样需要被重写掉，否则每次启动都会重试")
    void nullAgentKeyIsStillPending() throws IOException {
        writeSettings("""
                [{"id":1,"agentId":null,"modelId":"7"}]
                """);

        assertNull(reader().read().orElseThrow().agentId(), "没选过 Agent 就是空值");
    }

    @Test
    @DisplayName("旧键不在：判为已迁完（再次启动零 DB IO 的判据）")
    void absentKeysMeanAlreadyConsumed() throws IOException {
        writeSettings("""
                [{"id":1,"modelId":"7","teamSize":10}]
                """);

        assertTrue(reader().read().isEmpty());
    }

    @Test
    @DisplayName("经仓储重写设置：只丢旧 agentId 键，档位与 19 位标识原样保留")
    void rewritingSettingsThroughRepositoryDropsOnlyLegacyKeys() throws IOException {
        writeSettings("""
                [{"id":1,"workspaceType":"local","permissionMode":"DELEGATED_APPROVAL","agentId":"987654321",
                  "modelId":"2120720297891090434","reasoningEffort":"medium","teamSize":15,"status":1}]
                """);
        UserConfigRepositoryImpl users = new UserConfigRepositoryImpl(settingsFile().toString());
        UserConfig current = users.findSingleton().orElseThrow();

        users.updateById(current);

        String rewritten = Files.readString(settingsFile());
        assertFalse(rewritten.contains("agentId"), "旧 Agent 键必须随重写消失");
        JsonNode record = new ObjectMapper().readTree(rewritten).get(0);
        assertEquals("2120720297891090434", record.path("modelId").asText(),
                "19 位模型标识必须原样保留（不得被精度截断）");
        assertEquals("DELEGATED_APPROVAL", record.path("permissionMode").asText(), "档位是全局设置，重写后照旧在");
        assertEquals("medium", record.path("reasoningEffort").asText(), "思考强度必须原样保留");
        assertEquals(15, record.path("teamSize").asInt(), "其它设置必须原样保留");
        assertTrue(reader().read().isEmpty(), "重写之后旧键不再出现");
        Optional<UserConfig> reloaded = users.findSingleton();
        assertTrue(reloaded.isPresent());
        assertEquals(MODEL_ID, reloaded.get().getModelId());
        assertEquals(AgentPermissionMode.DELEGATED_APPROVAL, reloaded.get().getPermissionMode());
        assertEquals(ReasoningEffort.MEDIUM, reloaded.get().getReasoningEffort());
    }
}
