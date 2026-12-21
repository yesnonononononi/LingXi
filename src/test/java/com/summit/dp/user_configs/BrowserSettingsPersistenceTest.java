package com.summit.dp.user_configs;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.local.LocalInstance;
import com.summit.dp.user_configs.domain.model.BrowserSettings;
import com.summit.dp.user_configs.domain.model.UserConfig;
import com.summit.dp.user_configs.infrastructure.repository.UserConfigRepositoryImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("浏览器与自动化设置：后端 settings.json 持久化与局部合并")
class BrowserSettingsPersistenceTest {

    @TempDir
    Path tempDir;

    @Test
    void persistsUnderBrowserSectionInSettingsJsonAndMergesPartialPatches() throws Exception {
        Path settingsFile = tempDir.resolve("settings.json");
        UserConfigRepositoryImpl repo = new UserConfigRepositoryImpl(settingsFile.toString());

        UserConfig created = UserConfig.defaultConfig();
        created.changeBrowserUaSanitization(true);
        created.changeBrowserSettings(BrowserSettings.builder()
                .autoOpenPanel(false)
                .actionTimeoutSec(30)
                .allowLocalNetwork(false)
                .blockedDomains(List.of("*.Bank.Internal.", "admin.internal/login", "admin.internal"))
                .confirmSensitiveActions(true)
                .searchEngine("google")
                .newWindowBehavior("external")
                .defaultZoom(125)
                .allowDevtools(false)
                .proxyUrl("socks5://127.0.0.1:1080")
                .build());
        repo.save(created);

        // 验证落盘在 settings.json 的 browser 分组内
        JsonNode root = new ObjectMapper().readTree(Files.readString(settingsFile));
        JsonNode browserNode = root.get(0).get("browser");
        assertNotNull(browserNode);
        assertTrue(browserNode.get("uaSanitization").asBoolean());
        assertFalse(browserNode.get("autoOpenPanel").asBoolean());
        assertEquals(30, browserNode.get("actionTimeoutSec").asInt());
        assertEquals("google", browserNode.get("searchEngine").asText());
        assertEquals(125, browserNode.get("defaultZoom").asInt());

        // 重新从磁盘读取并做局部补丁合并，未传字段必须保持原值
        UserConfig reloaded = repo.findSingleton().orElseThrow();
        reloaded.changeBrowserSettings(BrowserSettings.builder()
                .showAgentHud(false)
                .build());
        repo.updateById(reloaded);

        BrowserSettings resolved = repo.findSingleton().orElseThrow().resolveBrowserSettings();
        assertFalse(resolved.getAutoOpenPanel());
        assertFalse(resolved.getShowAgentHud());
        assertEquals(30, resolved.getActionTimeoutSec());
        assertFalse(resolved.getAllowLocalNetwork());
        assertEquals(List.of("*.bank.internal", "admin.internal"), resolved.getBlockedDomains());
        assertTrue(resolved.getConfirmSensitiveActions());
        assertEquals("google", resolved.getSearchEngine());
        assertEquals("external", resolved.getNewWindowBehavior());
        assertEquals(125, resolved.getDefaultZoom());
        assertFalse(resolved.getAllowDevtools());
        assertEquals("socks5://127.0.0.1:1080", resolved.getProxyUrl());
    }

    @Test
    @DisplayName("归一：越界数值裁剪到边界，未知枚举回落缺省")
    void clampsRangesAndFallsBackForUnknownEnums() {
        BrowserSettings resolved = BrowserSettings.resolved(BrowserSettings.builder()
                .actionTimeoutSec(2)
                .defaultZoom(300)
                .searchEngine("yandex")
                .newWindowBehavior("popup")
                .build());

        assertEquals(BrowserSettings.MIN_ACTION_TIMEOUT_SEC, resolved.getActionTimeoutSec());
        assertEquals(BrowserSettings.MAX_ZOOM_PERCENT, resolved.getDefaultZoom());
        assertEquals(BrowserSettings.DEFAULT_SEARCH_ENGINE, resolved.getSearchEngine());
        assertEquals(BrowserSettings.DEFAULT_NEW_WINDOW_BEHAVIOR, resolved.getNewWindowBehavior());
    }

    @Test
    @DisplayName("局部补丁：空列表清空黑名单，null 补丁保持原值，非法代理地址被拒绝")
    void patchSemantics() {
        UserConfig config = UserConfig.defaultConfig();
        config.changeBrowserSettings(BrowserSettings.builder()
                .blockedDomains(List.of("*.a.invalid", "b.invalid"))
                .proxyUrl("socks5://127.0.0.1:1080")
                .build());
        config.changeBrowserSettings(BrowserSettings.builder().blockedDomains(List.of()).build());
        config.changeBrowserSettings(null);

        BrowserSettings resolved = config.resolveBrowserSettings();
        assertTrue(resolved.getBlockedDomains().isEmpty());
        assertEquals("socks5://127.0.0.1:1080", resolved.getProxyUrl());
        assertThrows(ClientException.class, () -> config.changeBrowserSettings(
                BrowserSettings.builder().proxyUrl("127.0.0.1:7890").build()));
    }
}
