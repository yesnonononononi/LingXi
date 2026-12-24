package com.summit.lx.ssh.application;

import com.summit.lx.profile.infrastructure.archive.ProfileArchive;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RemoteConfigBundleTest {

    @TempDir
    Path configDir;

    @Test
    void prepareStripsMachineLocalFieldsExcludesUnmanagedAndRetainsRemotePaths() throws Exception {
        Files.writeString(configDir.resolve("settings.json"),
                """
                [{"id":"1","storage":{"dataDir":"D:\\\\win\\\\data","skillDir":"D:\\\\win\\\\skill"},"theme":"dark"}]
                """, StandardCharsets.UTF_8);
        Files.writeString(configDir.resolve("models.json"),
                """
                [{"id":"m1","name":"DeepSeek"}]
                """, StandardCharsets.UTF_8);
        Files.writeString(configDir.resolve("workspaces.json"),
                """
                [{"id":"w1","hostDir":"D:\\\\code"}]
                """, StandardCharsets.UTF_8);
        Files.writeString(configDir.resolve("mcp-auth.json"), "{\"oauth\":true}", StandardCharsets.UTF_8);
        Files.writeString(configDir.resolve("mcp.json"),
                """
                [
                  {"id":1,"name":"host-browser","source":"HOST","url":"http://127.0.0.1:41000/mcp"},
                  {"id":2,"name":"user-mcp","source":"USER","url":"https://example.com/mcp"}
                ]
                """, StandardCharsets.UTF_8);
        Files.writeString(configDir.resolve("acp-peers.json"),
                "[{\"id\":1,\"peerKey\":\"codex\",\"command\":\"codex-acp\"}]", StandardCharsets.UTF_8);
        Files.writeString(configDir.resolve("sandbox-security-rule-files.json"),
                "[{\"id\":1,\"revision\":1,\"rules\":[]}]", StandardCharsets.UTF_8);
        Path memoryFile = configDir.getParent().resolve("memory/user/memory.md");
        Files.createDirectories(memoryFile.getParent());
        Files.writeString(memoryFile, "# local memory\n", StandardCharsets.UTF_8);

        RemoteConfigBundle bundle = new RemoteConfigBundle(
                new ProfileArchive(configDir.resolve("settings.json").toString(), memoryFile.toString()));

        RemoteConfigBundle.Prepared seeded = bundle.prepare(Map.of());
        assertTrue(seeded.files().containsKey("settings.json"));
        assertTrue(seeded.files().containsKey("models.json"));
        assertTrue(seeded.files().containsKey("acp-peers.json"));
        assertTrue(seeded.files().containsKey("sandbox-security-rule-files.json"));
        assertFalse(seeded.files().containsKey(ProfileArchive.USER_MEMORY_FILE), "用户记忆不属于远端 config/ 同步口径");
        assertFalse(seeded.files().containsKey("workspaces.json"));
        assertFalse(seeded.files().containsKey("mcp-auth.json"));
        assertFalse(seeded.files().get("mcp.json").contains("host-browser"), "宿主瞬态 MCP 不得同步到远端");
        assertTrue(seeded.files().get("mcp.json").contains("user-mcp"), "用户自配 MCP 应同步到远端");
        assertEquals(1, seeded.counts().get("mcp.json"));
        assertFalse(seeded.files().get("settings.json").contains("win"), "本机路径不得带到远端");
        assertTrue(seeded.clearedFields().contains("settings.json:storage.dataDir"));
        assertTrue(seeded.clearedFields().contains("settings.json:storage.skillDir"));
        assertEquals(1, seeded.counts().get("models.json"));

        String remoteSettings = """
                [{"id":"1","storage":{"dataDir":"/srv/lx/data","skillDir":"/srv/lx/skill"}}]
                """;
        RemoteConfigBundle.Prepared overwritten = bundle.prepare(Map.of("settings.json", remoteSettings));
        assertTrue(overwritten.files().get("settings.json").contains("/srv/lx/data"), "覆盖时应保留远端数据目录");
        assertTrue(overwritten.files().get("settings.json").contains("/srv/lx/skill"), "覆盖时应保留远端技能目录");
        assertTrue(overwritten.files().get("settings.json").contains("dark"));
    }

    @Test
    void writeConfigTarGzMarksEveryFileOwnerOnly() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        RemoteConfigBundle.writeConfigTarGz(Map.of(
                "models.json", "[{\"apiKey\":\"secret\"}]",
                "settings.json", "[{\"id\":\"1\"}]"
        ), out);

        Map<String, Integer> modes = new HashMap<>();
        try (GzipCompressorInputStream gzip = new GzipCompressorInputStream(new ByteArrayInputStream(out.toByteArray()));
             TarArchiveInputStream tar = new TarArchiveInputStream(gzip)) {
            TarArchiveEntry entry;
            while ((entry = tar.getNextEntry()) != null) {
                modes.put(entry.getName(), entry.getMode() & 0777);
            }
        }
        assertEquals(0600, modes.get("models.json"));
        assertEquals(0600, modes.get("settings.json"));
    }
}
