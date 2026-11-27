package com.summit.dp.workflow.application.chat;

import com.summit.dp.agent.application.vo.AgentVO;
import com.summit.dp.personalization.application.vo.PersonalizationVO;
import com.summit.dp.personalization.domain.model.ReplyStylePreset;
import com.summit.dp.team.application.vo.TeamVO;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class BusinessSystemPromptBuilderTest {

    /** 产品能力段：渲染语法 + 产品文档，顺序由 BusinessSystemPromptBuilder 定稿。 */
    private static final String PRODUCT_SECTIONS =
            RenderSyntaxPrompt.SECTION + "\n\n" + ProductDocsPrompt.SECTION + "\n\n" + DevEnvironmentPrompt.SECTION;


    @Test
    void preferencesSitBetweenDefaultsAndTeamWithoutLosingMultilineInstructions() {
        PersonalizationVO preferences = new PersonalizationVO();
        preferences.setCommonAgentName(" 灵犀 ");
        preferences.setTitle(" 小林 ");
        preferences.setReplyStyle(ReplyStylePreset.DIRECT.getContent());
        preferences.setCustomInstruction(" 先给结论\n再说明证据 ");
        String prompt = new BusinessSystemPromptBuilder("默认规则").buildRootPrompt("团队模式", preferences);
        assertEquals("默认规则\n\n" + PRODUCT_SECTIONS + "\n\n# 用户个性化偏好\n\n"
                + "## 助手名字\n与用户交流时，使用用户指定的助手名字：\n灵犀\n\n"
                + "## 用户称呼\n称呼用户时，使用以下称呼：\n小林\n\n"
                + "## 回复风格\n" + ReplyStylePreset.DIRECT.getContent() + "\n\n"
                + "## 用户偏好与自定义指令\n先给结论\n再说明证据\n\n团队模式", prompt);
    }

    @Test
    void customStyleTextIsUsedVerbatimAndEmptyStyleAddsNoHeading() {
        PersonalizationVO preferences = new PersonalizationVO();
        preferences.setReplyStyle("  用东北话回答，先给结论  ");
        assertEquals(PRODUCT_SECTIONS + "\n\n# 用户个性化偏好\n\n## 回复风格\n用东北话回答，先给结论",
                new BusinessSystemPromptBuilder("").buildRootPrompt(null, preferences));

        preferences.setReplyStyle("");
        assertEquals(PRODUCT_SECTIONS, new BusinessSystemPromptBuilder("").buildRootPrompt(null, preferences));
    }

    @Test
    void emptyPreferencesAndDefaultStyleDoNotAddHeadingsOrSeparators() {
        PersonalizationVO preferences = new PersonalizationVO();
        preferences.setCommonAgentName(" \n ");
        preferences.setTitle("");
        preferences.setReplyStyle("");
        BusinessSystemPromptBuilder builder = new BusinessSystemPromptBuilder("默认规则");
        assertEquals("默认规则\n\n" + PRODUCT_SECTIONS + "\n\n团队模式", builder.buildRootPrompt("团队模式", preferences));
        // 渲染语法是产品能力说明，与「全局规则/角色」是否为空无关：没有别的内容时它就是全部内容。
        assertEquals(PRODUCT_SECTIONS, new BusinessSystemPromptBuilder("").buildRootPrompt(null, preferences));
        preferences.setCustomInstruction("只输出必要信息");
        assertEquals(PRODUCT_SECTIONS + "\n\n# 用户个性化偏好\n\n## 用户偏好与自定义指令\n只输出必要信息",
                new BusinessSystemPromptBuilder("").buildRootPrompt(null, preferences));
    }

    @Test
    void rootKeepsGlobalRulesBeforeRoleAndPreservesInternalNewlines() {
        BusinessSystemPromptBuilder builder = new BusinessSystemPromptBuilder("  全局规则\n第二条  ");
        assertEquals("全局规则\n第二条\n\n" + PRODUCT_SECTIONS + "\n\n角色提示", builder.buildRootPrompt("  角色提示  "));
        assertEquals("全局规则\n第二条\n\n" + PRODUCT_SECTIONS + "\n\n另一个角色", builder.buildRootPrompt("另一个角色"));
    }

    @Test
    void emptySectionsDoNotLeaveSeparators() {
        BusinessSystemPromptBuilder configured = new BusinessSystemPromptBuilder(" 全局规则 ");
        assertEquals("全局规则\n\n" + PRODUCT_SECTIONS, configured.buildRootPrompt(null));
        assertEquals("全局规则\n\n" + PRODUCT_SECTIONS, configured.buildRootPrompt(" \n "));

        BusinessSystemPromptBuilder empty = new BusinessSystemPromptBuilder(null);
        assertEquals(PRODUCT_SECTIONS + "\n\n角色提示", empty.buildRootPrompt(" 角色提示 "));
        assertEquals(PRODUCT_SECTIONS, empty.buildRootPrompt(null));
        assertEquals(PRODUCT_SECTIONS, new BusinessSystemPromptBuilder(" \n ").buildRootPrompt(" \n "));
    }

    @Test
    void memberKeepsRoleAndRosterWithoutPerDelegationContext() {
        AgentVO member = new AgentVO();
        member.setId(6L);
        member.setPrompt("成员人设");
        AgentVO commander = new AgentVO();
        commander.setId(5L);
        commander.setName("主理人");
        TeamVO team = TeamVO.builder().commanderAgentId(5L).description("团队描述")
                .agents(List.of(member, commander)).build();

        String prompt = new BusinessSystemPromptBuilder("全局规则").buildMemberPrompt(member, team);

        assertTrue(prompt.startsWith("成员人设\n"));
        assertTrue(prompt.contains("团队描述"));
        assertTrue(prompt.contains("- id: 5"));
        assertFalse(prompt.contains("- id: 6"));
        assertFalse(prompt.contains("任务上下文"), "委派上下文每次委派都不同，不属于系统提示词: " + prompt);
        assertFalse(prompt.contains("全局规则"));
    }

    @Test
    void missingTeamIsAStandaloneWorkerNotATeamMember() {
        AgentVO member = new AgentVO();
        member.setId(6L);
        member.setPrompt("成员人设");

        String prompt = new BusinessSystemPromptBuilder("").buildMemberPrompt(member, null);
        // 没有团队就没有主理人与队友名单：走独任执行者话术，交付口径不变
        assertFalse(prompt.contains("主理人的 agentId 是"), "无团队时不该出现主理人说法: " + prompt);
        assertFalse(prompt.contains("暂无其他团队成员"));
        assertTrue(prompt.contains("交付要求"));
        assertFalse(prompt.contains("任务上下文"));
    }

    @Test
    void springInjectsTheConfiguredGlobalPrompt() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.getEnvironment().getPropertySources().addFirst(
                    new MapPropertySource("提示词测试", Map.of("lingxi.system-prompt", "配置规则")));
            context.register(BusinessSystemPromptBuilder.class);
            context.register(ProductPromptSections.class);
            context.register(RenderSyntaxPrompt.class);
            context.register(ProductDocsPrompt.class);
            context.register(DevEnvironmentPrompt.class);
            context.registerBean(ProjectMemoryPrompt.class, () -> workspace -> "");
            context.refresh();
            assertEquals("配置规则\n\n" + PRODUCT_SECTIONS + "\n\n角色提示",
                    context.getBean(BusinessSystemPromptBuilder.class).buildRootPrompt("角色提示"));
        }
    }
}
