package com.summit.lx.workflow.application.chat.schema.formatter;

import com.summit.lx.session.domain.model.SkillSchema;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.skill.application.service.SkillBlockRenderer;
import com.summit.lx.skill.application.service.SkillQueryService;
import com.summit.runtime.skill.DefaultSkillResolver;
import com.summit.runtime.skill.FileSystemSkillLoader;
import com.summit.lx.workflow.application.chat.ChatInputRules;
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
 * 技能选择的格式化：选定技能在组装模型输入时按当前技能目录解析成正文块，
 * 落库只留技能名，超预算则明确拒并指名技能。
 */
class SkillFormatterStrategyTest {

    private static final long SESSION = 700L;
    private static final int DEFAULT_MAX_CHARS = 200_000;

    @TempDir
    Path tempDir;

    @Test
    @DisplayName("模型文本：块里带解析出的入口路径与资源目录，落库只留技能名")
    void skillBlockCarriesResolvedPathAndContent() throws Exception {
        Path file = writeSkill("demo", "示例技能", "## 步骤\n按这里做");
        ChatInputSchemaFormatter formatter = formatter(DEFAULT_MAX_CHARS);

        ChatInputSchemaFormatter.FormattedResult result = formatter.format(SESSION, "照这个技能做", 0,
                List.of(new SkillSchema("demo")));

        String text = result.finalModelText();
        assertTrue(text.startsWith("照这个技能做\n\n[技能: demo]"), text);
        assertTrue(text.contains("path: " + file.toAbsolutePath().normalize()), text);
        assertTrue(text.contains("resourceDirectory: " + file.toAbsolutePath().normalize().getParent()), text);
        assertTrue(text.contains("content:\n---\nname: demo"), "正文是 SKILL.md 原文，元信息头也在内");
        assertTrue(text.contains("## 步骤"), text);
        assertTrue(result.extraImages().isEmpty(), "技能不带图");
        assertEquals(List.of(new SkillSchema("demo")), result.persistedSchemas(), "落库态只留技能名，不存正文");
    }

    @Test
    @DisplayName("预算：已拼正文先扣，超出剩余额度时拒收并指名技能（不截断）")
    void skillOverRemainingBudgetIsRejectedByName() throws Exception {
        writeSkill("demo", "示例技能", "## 步骤\n" + "按这里做".repeat(40));
        ChatInputSchemaFormatter formatter = formatter(120);

        ClientException failure = assertThrows(ClientException.class,
                () -> formatter.format(SESSION, "前文已经占位", 0, List.of(new SkillSchema("demo"))));
        assertTrue(failure.getMessage().contains("demo"), failure.getMessage());
        assertTrue(failure.getMessage().contains("剩余输入额度"), failure.getMessage());
    }

    @Test
    @DisplayName("技能不在清单里：明确失败并带名字，不静默产出一段空文本")
    void unknownSkillFailsWithName() throws Exception {
        writeSkill("demo", "示例技能", "正文");
        SkillFormatterStrategy strategy = new SkillFormatterStrategy(skillQueryService(), new SkillBlockRenderer());

        ClientException failure = assertThrows(ClientException.class,
                () -> strategy.format(new SkillSchema("ghost"),
                        new InputSchemaFormatterStrategy.FormatContext(SESSION, 1, DEFAULT_MAX_CHARS)));
        assertTrue(failure.getMessage().contains("ghost"), failure.getMessage());
    }

    private Path writeSkill(String name, String description, String body) throws Exception {
        Path file = Files.createDirectories(tempDir.resolve(name)).resolve("SKILL.md");
        Files.writeString(file, "---\nname: " + name + "\ndescription: " + description + "\n---\n\n" + body + "\n");
        return file;
    }

    private SkillQueryService skillQueryService() {
        return new SkillQueryService(new FileSystemSkillLoader(new DefaultSkillResolver()),
                () -> List.of(tempDir));
    }

    private ChatInputSchemaFormatter formatter(int maxChars) {
        return new ChatInputSchemaFormatter(List.of(new SkillFormatterStrategy(skillQueryService(), new SkillBlockRenderer())),
                new ChatInputRules(maxChars));
    }
}
