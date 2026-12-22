package com.summit.dp.skill.application.service;

import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.skill.application.vo.SkillDetailVO;
import com.summit.dp.skill.application.vo.SkillVO;
import com.summit.runtime.skill.DefaultSkillResolver;
import com.summit.runtime.skill.FileSystemSkillLoader;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 设置页「技能」页签的查询口径：清单与详情同走框架 {@code SkillLoader} 这条解析链路。
 */
class SkillQueryServiceTest {

    @TempDir
    Path tempDir;

    @Test
    @DisplayName("详情：正文是 SKILL.md 原文，入口路径就是框架给出的那一份")
    void detailCarriesContentAndResolvedPath() throws Exception {
        Path skillFile = writeSkill(tempDir, "demo", "示例技能", "## 正文");
        SkillQueryService service = serviceWith(List.of(tempDir));

        assertEquals(List.of(new SkillVO("demo", "示例技能")), service.listSkills());

        SkillDetailVO detail = service.skillDetail("demo");
        assertEquals("demo", detail.name());
        assertEquals("示例技能", detail.description());
        assertEquals(skillFile.toAbsolutePath().normalize().toString(), detail.path());
        assertTrue(detail.content().contains("## 正文"), "正文即文件内容");
        assertTrue(detail.content().contains("name: demo"), "元信息头随原文一并返回，界面看到的就是文件本身");
    }

    @Test
    @DisplayName("同名技能两处都有：详情读的是靠前那根胜出的那份")
    void detailReadsTheWinningRoot() throws Exception {
        Path userRoot = Files.createDirectories(tempDir.resolve("user"));
        Path bundledRoot = Files.createDirectories(tempDir.resolve("bundled"));
        Path userFile = writeSkill(userRoot, "demo", "用户版描述", "用户版正文");
        writeSkill(bundledRoot, "demo", "内置版描述", "内置版正文");

        SkillQueryService service = serviceWith(List.of(userRoot, bundledRoot));

        assertEquals(List.of(new SkillVO("demo", "用户版描述")), service.listSkills());
        SkillDetailVO detail = service.skillDetail("demo");
        assertEquals(userFile.toAbsolutePath().normalize().toString(), detail.path());
        assertTrue(detail.content().contains("用户版正文"), "不能读成后面那根同名的那份");
    }

    @Test
    @DisplayName("能力关闭（无根目录）：清单为空，详情明确失败并带上名字")
    void disabledCapabilityAnswersEmptyListAndExplicitFailure() {
        SkillQueryService service = serviceWith(List.of());

        assertEquals(List.of(), service.listSkills());
        ClientException error = assertThrows(ClientException.class, () -> service.skillDetail("demo"));
        assertTrue(error.getMessage().contains("demo"));
    }

    private Path writeSkill(Path root, String name, String description, String body) throws Exception {
        Path file = Files.createDirectories(root.resolve(name)).resolve("SKILL.md");
        Files.writeString(file, "---\nname: " + name + "\ndescription: " + description + "\n---\n\n" + body + "\n");
        return file;
    }

    private static SkillQueryService serviceWith(List<Path> roots) {
        return new SkillQueryService(new FileSystemSkillLoader(new DefaultSkillResolver()), () -> roots);
    }
}
