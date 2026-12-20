package com.summit.dp.workflow.application.chat;

import com.summit.core.agent.ToolSpec;
import com.summit.dp.agent.application.vo.AgentVO;
import com.summit.dp.personalization.application.vo.PersonalizationVO;
import com.summit.dp.personalization.domain.model.ReplyStylePreset;
import com.summit.dp.team.application.vo.TeamVO;
import com.summit.dp.tools.application.port.ToolCatalog;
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

    /** 可写档：根提示词测试不关心记忆段，用显式可写清单代替「toolSpec 传 null」这种隐式默认。 */
    private static final ToolSpec WRITABLE_SPEC = ToolSpec.builder()
            .toolList(List.of(ToolCatalog.WRITE_FILE)).build();


    @Test
    void preferencesSitBetweenDefaultsAndTeamWithoutLosingMultilineInstructions() {
        PersonalizationVO preferences = new PersonalizationVO();
        preferences.setCommonAgentName(" 灵犀 ");
        preferences.setTitle(" 小林 ");
        preferences.setReplyStyle(ReplyStylePreset.DIRECT.getContent());
        preferences.setCustomInstruction(" 先给结论\n再说明证据 ");
        String prompt = new BusinessSystemPromptBuilder("默认规则").buildRootPrompt("团队模式", preferences, null, WRITABLE_SPEC);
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
                new BusinessSystemPromptBuilder("").buildRootPrompt(null, preferences, null, WRITABLE_SPEC));

        preferences.setReplyStyle("");
        assertEquals(PRODUCT_SECTIONS, new BusinessSystemPromptBuilder("").buildRootPrompt(null, preferences, null, WRITABLE_SPEC));
    }

    @Test
    void emptyPreferencesAndDefaultStyleDoNotAddHeadingsOrSeparators() {
        PersonalizationVO preferences = new PersonalizationVO();
        preferences.setCommonAgentName(" \n ");
        preferences.setTitle("");
        preferences.setReplyStyle("");
        BusinessSystemPromptBuilder builder = new BusinessSystemPromptBuilder("默认规则");
        assertEquals("默认规则\n\n" + PRODUCT_SECTIONS + "\n\n团队模式", builder.buildRootPrompt("团队模式", preferences, null, WRITABLE_SPEC));
        // 渲染语法是产品能力说明，与「全局规则/角色」是否为空无关：没有别的内容时它就是全部内容。
        assertEquals(PRODUCT_SECTIONS, new BusinessSystemPromptBuilder("").buildRootPrompt(null, preferences, null, WRITABLE_SPEC));
        preferences.setCustomInstruction("只输出必要信息");
        assertEquals(PRODUCT_SECTIONS + "\n\n# 用户个性化偏好\n\n## 用户偏好与自定义指令\n只输出必要信息",
                new BusinessSystemPromptBuilder("").buildRootPrompt(null, preferences, null, WRITABLE_SPEC));
    }

    @Test
    void rootKeepsGlobalRulesBeforeRoleAndPreservesInternalNewlines() {
        BusinessSystemPromptBuilder builder = new BusinessSystemPromptBuilder("  全局规则\n第二条  ");
        assertEquals("全局规则\n第二条\n\n" + PRODUCT_SECTIONS + "\n\n角色提示", builder.buildRootPrompt("  角色提示  ", null, null, WRITABLE_SPEC));
        assertEquals("全局规则\n第二条\n\n" + PRODUCT_SECTIONS + "\n\n另一个角色", builder.buildRootPrompt("另一个角色", null, null, WRITABLE_SPEC));
    }

    @Test
    void emptySectionsDoNotLeaveSeparators() {
        BusinessSystemPromptBuilder configured = new BusinessSystemPromptBuilder(" 全局规则 ");
        assertEquals("全局规则\n\n" + PRODUCT_SECTIONS, configured.buildRootPrompt(null, null, null, WRITABLE_SPEC));
        assertEquals("全局规则\n\n" + PRODUCT_SECTIONS, configured.buildRootPrompt(" \n ", null, null, WRITABLE_SPEC));

        BusinessSystemPromptBuilder empty = new BusinessSystemPromptBuilder(null);
        assertEquals(PRODUCT_SECTIONS + "\n\n角色提示", empty.buildRootPrompt(" 角色提示 ", null, null, WRITABLE_SPEC));
        assertEquals(PRODUCT_SECTIONS, empty.buildRootPrompt(null, null, null, WRITABLE_SPEC));
        assertEquals(PRODUCT_SECTIONS, new BusinessSystemPromptBuilder(" \n ").buildRootPrompt(" \n ", null, null, WRITABLE_SPEC));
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

        String prompt = new BusinessSystemPromptBuilder("全局规则").buildMemberPrompt(member, team, 500L, null, WRITABLE_SPEC);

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

        String prompt = new BusinessSystemPromptBuilder("").buildMemberPrompt(member, null, 500L, null, WRITABLE_SPEC);
        // 没有团队就没有主理人与队友名单：走独任执行者话术，交付口径不变
        assertFalse(prompt.contains("主理人的 subSessionId 是"), "无团队时不该出现主理人说法: " + prompt);
        assertFalse(prompt.contains("暂无其他团队成员"));
        assertTrue(prompt.contains("交付要求"));
        assertFalse(prompt.contains("任务上下文"));
    }

    @Test
    void readOnlySubAgentsDropDiskWriteRequirementsAndExplainReadOnlyBoundary() {
        AgentVO member = new AgentVO();
        member.setId(6L);
        member.setPrompt("只读探索员");
        AgentVO commander = new AgentVO();
        commander.setId(5L);
        commander.setName("主理人");
        TeamVO team = TeamVO.builder().commanderAgentId(5L).description("团队描述")
                .agents(List.of(member, commander)).build();
        ToolSpec readOnlySpec = ToolSpec.builder()
                .toolList(List.of(ToolCatalog.READ_FILE, ToolCatalog.SEARCH_FILES,
                        ToolCatalog.LOAD_MEMORY, ToolCatalog.SEARCH_WIKI))
                .build();
        ToolSpec writableSpec = ToolSpec.builder()
                .toolList(List.of(ToolCatalog.READ_FILE, ToolCatalog.WRITE_FILE))
                .build();

        BusinessSystemPromptBuilder builder = new BusinessSystemPromptBuilder("");
        String soloReadOnly = builder.buildMemberPrompt(member, null, 500L, null, readOnlySpec);
        assertTrue(soloReadOnly.contains("只有只读权限"), soloReadOnly);
        assertFalse(soloReadOnly.contains("产物与验证记录必须落在工作目录里"), soloReadOnly);

        String teamReadOnly = builder.buildMemberPrompt(member, team, 500L, null, readOnlySpec);
        assertTrue(teamReadOnly.contains("只有只读权限"), teamReadOnly);
        assertFalse(teamReadOnly.contains("把产物和验证记录写入工作目录"), teamReadOnly);

        String writableSolo = builder.buildMemberPrompt(member, null, 500L, null, writableSpec);
        assertTrue(writableSolo.contains("产物与验证记录必须落在工作目录里"), writableSolo);

        // Plan 语义（READ_ONLY_REVIEW）只把写工具塞进黑名单，静态清单里仍然保留：
        // 判据必须看黑名单，否则只读会话会被误判成可写并继续被要求写盘。
        ToolSpec planSpec = ToolSpec.builder()
                .toolList(List.of(ToolCatalog.READ_FILE, ToolCatalog.WRITE_FILE))
                .forbiddenTools(List.of(ToolCatalog.WRITE_FILE))
                .build();
        String planSolo = builder.buildMemberPrompt(member, null, 500L, null, planSpec);
        assertTrue(planSolo.contains("只有只读权限"), planSolo);
        assertFalse(planSolo.contains("产物与验证记录必须落在工作目录里"), planSolo);
        String planTeam = builder.buildMemberPrompt(member, team, 500L, null, planSpec);
        assertTrue(planTeam.contains("只有只读权限"), planTeam);
    }

    @Test
    void springInjectsTheConfiguredGlobalPrompt() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.getEnvironment().getPropertySources().addFirst(
                    new MapPropertySource("提示词测试", Map.of(
                            "lingxi.system-prompt", "配置规则",
                            // 不打安装位置：本用例断言的是段落顺序与拼接口径，
                            // 给了真实目录会让文档段带上绝对路径，与 SECTION 的期望对不上。
                            "lingxi.sandbox.application-directory", "")));
            context.register(BusinessSystemPromptBuilder.class);
            context.register(ProductPromptSections.class);
            context.register(RenderSyntaxPrompt.class);
            context.register(ProductDocsPrompt.class);
            context.register(DevEnvironmentPrompt.class);
            context.register(BundledPythonPrompt.class);
            context.registerBean(ProjectMemoryPrompt.class, () -> (workspace, toolSpec) -> "");
            context.refresh();
            assertEquals("配置规则\n\n" + PRODUCT_SECTIONS + "\n\n角色提示",
                    context.getBean(BusinessSystemPromptBuilder.class).buildRootPrompt("角色提示", null, null, WRITABLE_SPEC));
        }
    }
}
