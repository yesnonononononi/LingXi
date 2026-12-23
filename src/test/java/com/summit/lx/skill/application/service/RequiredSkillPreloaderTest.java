package com.summit.lx.skill.application.service;

import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.skill.application.vo.SkillDetailVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link RequiredSkillPreloader} 的解析、报错语义与去重口径单测。
 */
class RequiredSkillPreloaderTest {

    private final SkillQueryService skillQueryService = mock(SkillQueryService.class);
    private final RequiredSkillPreloader preloader =
            new RequiredSkillPreloader(skillQueryService, new SkillBlockRenderer());

    @Test
    @DisplayName("空清单直接返回空列表，不查询技能目录")
    void emptyRequiredSkillsReturnsEmpty() {
        assertEquals(List.of(), preloader.preload("测试智能体", null, List.of()));
        assertEquals(List.of(), preloader.preload("测试智能体", List.of(), List.of("a")));
        verifyNoInteractions(skillQueryService);
    }

    @Test
    @DisplayName("技能目录未启用时单独报错，指名智能体并提示先启用技能目录")
    void disabledSkillDirectoryFailsClearly() {
        when(skillQueryService.enabled()).thenReturn(false);

        ClientException failure = assertThrows(ClientException.class,
                () -> preloader.preload("研发助手", List.of("demo"), List.of()));

        assertTrue(failure.getMessage().contains("研发助手"), failure.getMessage());
        assertTrue(failure.getMessage().contains("未启用技能目录"), failure.getMessage());
    }

    @Test
    @DisplayName("预置技能缺失时报错指名智能体与技能，并给出恢复路径")
    void missingSkillFailsWithAgentAndSkillName() {
        when(skillQueryService.enabled()).thenReturn(true);
        when(skillQueryService.skillDetail("ghost"))
                .thenThrow(new ClientException("技能不存在或已被移除：ghost"));

        ClientException failure = assertThrows(ClientException.class,
                () -> preloader.preload("研发助手", List.of("ghost"), List.of()));

        assertTrue(failure.getMessage().contains("研发助手"), failure.getMessage());
        assertTrue(failure.getMessage().contains("ghost"), failure.getMessage());
        assertTrue(failure.getMessage().contains("设置 → 智能体"), failure.getMessage());
    }

    @Test
    @DisplayName("跳过本轮用户已选技能，其余按配置顺序渲染为预置技能块")
    void skipsAlreadySelectedAndRendersRemainingInOrder() {
        when(skillQueryService.enabled()).thenReturn(true);
        when(skillQueryService.skillDetail("alpha")).thenReturn(
                new SkillDetailVO("alpha", "a", "/skills/alpha/SKILL.md", "alpha body"));
        when(skillQueryService.skillDetail("gamma")).thenReturn(
                new SkillDetailVO("gamma", "g", "/skills/gamma/SKILL.md", "gamma body"));

        List<String> blocks = preloader.preload("研发助手", List.of("alpha", "beta", "gamma"), List.of("beta"));

        assertEquals(2, blocks.size());
        assertTrue(blocks.get(0).startsWith("[预置技能: alpha]\nname: alpha\n"), blocks.get(0));
        assertTrue(blocks.get(0).contains("alpha body"), blocks.get(0));
        assertTrue(blocks.get(1).startsWith("[预置技能: gamma]\nname: gamma\n"), blocks.get(1));
        assertTrue(blocks.get(1).contains("gamma body"), blocks.get(1));
    }
}
