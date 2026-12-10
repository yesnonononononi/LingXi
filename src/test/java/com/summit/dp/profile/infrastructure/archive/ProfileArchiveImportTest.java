package com.summit.dp.profile.infrastructure.archive;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.dp.profile.api.vo.ProfileImportReportVO;
import com.summit.dp.profile.application.service.ProfileArchiveService;
import com.summit.dp.profile.infrastructure.crypto.ProfileCipher;
import com.summit.dp.shared.exception.ClientException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 配置包导入导出：整包覆盖、机器相关字段剥离、导入前备份、格式版本拒绝。 */
class ProfileArchiveImportTest {

    private static final String PASSWORD = "lingxi-profile";

    /** 老机器：带本机路径，导出时必须被剥掉。 */
    private static final String SOURCE_SETTINGS = """
            [{"id":1,"modelId":9,"dataDir":"D:/old-machine/data","skillDir":"D:/old-machine/skill"}]
            """;
    private static final String SOURCE_MODELS = """
            [{"id":5,"modelName":"gpt-test","apiKey":"sk-imported"}]
            """;

    /** 新机器：导入前已有自己的配置，覆盖后必须能在备份里找回。 */
    private static final String TARGET_SETTINGS = """
            [{"id":1,"modelId":1,"dataDir":"D:/target-machine/data"}]
            """;
    private static final String TARGET_AGENTS = """
            [{"id":7,"name":"旧智能体"}]
            """;

    @TempDir
    Path root;

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void importOverwritesConfigAndClearsMachineLocalFields() throws IOException {
        Path source = prepare("source");
        Files.writeString(source.resolve("settings.json"), SOURCE_SETTINGS);
        Files.writeString(source.resolve("models.json"), SOURCE_MODELS);

        Path target = prepare("target");
        Files.writeString(target.resolve("settings.json"), TARGET_SETTINGS);
        Files.writeString(target.resolve("agents.json"), TARGET_AGENTS);

        byte[] archive = serviceFor(source).export(PASSWORD);
        ProfileImportReportVO report = serviceFor(target)
                .importArchive(new MockMultipartFile("file", "profile.lxprofile", "application/octet-stream", archive), PASSWORD);

        JsonNode settings = mapper.readTree(Files.readString(target.resolve("settings.json")));
        assertEquals(9, settings.get(0).path("modelId").asInt(), "包里带的设置必须覆盖本机同名字段");
        assertTrue(settings.get(0).path("dataDir").isMissingNode(), "数据目录必须被剥掉，否则新机库位置被指向老机目录");

        assertEquals(1, report.applied().get("models.json"));
        assertTrue(report.clearedMachineLocal().contains("settings.json:dataDir"));

        JsonNode backupSettings = mapper.readTree(
                Files.readString(Path.of(report.backupDir()).resolve("settings.json")));
        assertEquals("D:/target-machine/data", backupSettings.get(0).path("dataDir").asText(),
                "备份必须是覆盖前的内容，否则无法回退");

        assertTrue(Files.readString(target.resolve("agents.json")).contains("旧智能体"),
                "包里没有的文件保持本机原样");
    }

    @Test
    void newerFormatVersionIsRejected() throws IOException {
        Path directory = prepare("versioned");
        Map<String, String> files = new LinkedHashMap<>();
        files.put(ProfileArchive.MANIFEST_FILE, "{\"formatVersion\":2}");
        files.put("settings.json", "[]");
        byte[] archive = new ProfileCipher().encrypt(new ProfileArchive(directory).zip(files), PASSWORD);

        ClientException error = assertThrows(ClientException.class, () -> serviceFor(directory)
                .importArchive(new MockMultipartFile("file", "future.lxprofile", "application/octet-stream", archive), PASSWORD));
        assertTrue(error.getMessage().contains("高于"), "版本不兼容要明确拒绝，而不是尽力解析");
        assertFalse(Files.exists(directory.resolve("settings.json")), "拒绝时不得写盘");
    }

    @Test
    void shortPasswordIsRejected() {
        ProfileArchiveService service = serviceFor(root);

        ClientException error = assertThrows(ClientException.class, () -> service.export("12345678901"));
        assertTrue(error.getMessage().contains("12"), "口令下限是安全边界，必须在服务层挡住");
    }

    private Path prepare(String name) throws IOException {
        Path directory = root.resolve(name);
        Files.createDirectories(directory);
        return directory;
    }

    private ProfileArchiveService serviceFor(Path directory) {
        return new ProfileArchiveService(new ProfileArchive(directory), new ProfileCipher(), new ObjectMapper());
    }
}
