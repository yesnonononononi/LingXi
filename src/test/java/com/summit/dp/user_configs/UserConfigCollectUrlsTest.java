package com.summit.dp.user_configs;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.user_configs.domain.model.CollectUrl;
import com.summit.dp.user_configs.domain.model.UserConfig;
import com.summit.dp.user_configs.infrastructure.repository.UserConfigRepositoryImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("网址收藏列表：settings.json 的 browser.collectUrls 持久化与归一")
class UserConfigCollectUrlsTest {

    @TempDir
    Path tempDir;

    @Test
    @DisplayName("落在 browser 分组内：去重保首条、标题回退主机名、空白图标不落盘")
    void persistsUnderBrowserSectionAndSanitizes() throws Exception {
        Path settingsFile = tempDir.resolve("settings.json");
        UserConfigRepositoryImpl repo = new UserConfigRepositoryImpl(settingsFile.toString());

        UserConfig config = UserConfig.defaultConfig();
        config.changeCollectUrls(List.of(
                CollectUrl.builder()
                        .url(" https://www.google.com/ ")
                        .title(" Google ")
                        .favicon(" https://www.google.com/favicon.ico ")
                        .createdAt(1700000000000L)
                        .build(),
                CollectUrl.builder().url("https://www.google.com/").title("重复的一条").build(),
                CollectUrl.builder().url("http://localhost:5173/app").title("   ").build(),
                CollectUrl.builder().url("https://example.com").title("Example").build(),
                CollectUrl.builder().url("   ").build()));
        repo.save(config);

        JsonNode browserNode = new ObjectMapper().readTree(Files.readString(settingsFile)).get(0).get("browser");
        assertNotNull(browserNode);
        JsonNode urls = browserNode.get("collectUrls");
        assertNotNull(urls, "收藏列表必须落在 browser 分组内");
        assertEquals(3, urls.size());
        assertEquals("https://www.google.com/", urls.get(0).get("url").asText());
        assertEquals("Google", urls.get(0).get("title").asText());
        assertEquals("https://www.google.com/favicon.ico", urls.get(0).get("favicon").asText());
        assertEquals(1700000000000L, urls.get(0).get("createdAt").asLong());
        assertEquals("localhost:5173", urls.get(1).get("title").asText());
        assertFalse(urls.get(1).has("favicon"), "空白图标不落盘");

        List<CollectUrl> reloaded = repo.findSingleton().orElseThrow().resolveCollectUrls();
        assertEquals(3, reloaded.size());
        assertEquals("https://example.com", reloaded.get(2).getUrl());
        assertEquals(1700000000000L, reloaded.get(0).getCreatedAt());
    }

    @Test
    @DisplayName("非 http/https 地址写入即拒绝；手改文件里的脏条目只在读侧剔除")
    void rejectsNonHttpSchemeOnWriteAndDropsItOnRead() throws Exception {
        UserConfig config = UserConfig.defaultConfig();
        assertThrows(ClientException.class, () -> config.changeCollectUrls(List.of(
                CollectUrl.builder().url("javascript:alert(1)").build())));
        assertThrows(ClientException.class, () -> config.changeCollectUrls(List.of(
                CollectUrl.builder().url("file:///C:/secret.txt").build())));
        assertTrue(config.resolveCollectUrls().isEmpty(), "被拒绝的列表不落地");

        Path settingsFile = tempDir.resolve("settings.json");
        Files.writeString(settingsFile, """
                [{"id":1,"browser":{"collectUrls":[
                  {"url":"javascript:alert(1)","title":"bad"},
                  {"url":"https://ok.example.com","title":"OK","createdAt":1}
                ]}}]
                """);
        UserConfigRepositoryImpl repo = new UserConfigRepositoryImpl(settingsFile.toString());
        List<CollectUrl> reloaded = repo.findSingleton().orElseThrow().resolveCollectUrls();
        assertEquals(1, reloaded.size());
        assertEquals("https://ok.example.com", reloaded.get(0).getUrl());
    }

    @Test
    @DisplayName("空列表清空收藏：settings.json 里不再出现 collectUrls 键")
    void emptyListClearsWithoutWritingEmptyArray() throws Exception {
        Path settingsFile = tempDir.resolve("settings.json");
        UserConfigRepositoryImpl repo = new UserConfigRepositoryImpl(settingsFile.toString());

        UserConfig config = UserConfig.defaultConfig();
        config.changeCollectUrls(List.of(CollectUrl.builder().url("https://example.com").build()));
        repo.save(config);
        config.changeCollectUrls(List.of());
        repo.updateById(config);

        JsonNode browserNode = new ObjectMapper().readTree(Files.readString(settingsFile)).get(0).get("browser");
        assertFalse(browserNode.has("collectUrls"));
        assertTrue(repo.findSingleton().orElseThrow().resolveCollectUrls().isEmpty());
    }
}
