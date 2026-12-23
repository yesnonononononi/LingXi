package com.summit.lx.workflow.application.chat;

import com.summit.core.agent.ToolSpec;
import com.summit.lx.agent.application.vo.AgentVO;
import com.summit.lx.personalization.application.vo.PersonalizationVO;
import com.summit.lx.personalization.domain.model.ReplyStylePreset;
import com.summit.lx.team.application.vo.TeamVO;
import com.summit.lx.tools.application.port.ToolCatalog;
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
        assertEquals("默认规则\n\n" + PRODUCT_SECTIONS + "\n\n# User Personalization Preferences\n\n"
                + "## Assistant Name\nWhen communicating with the user, use the user-specified assistant name:\n灵犀\n\n"
                + "## User Title\nWhen addressing the user, use the following form of address:\n小林\n\n"
                + "## Reply Style\n" + ReplyStylePreset.DIRECT.getContent() + "\n\n"
                + "## User Preferences and Custom Instructions\n先给结论\n再说明证据\n\n团队模式", prompt);
    }

    @Test
    void customStyleTextIsUsedVerbatimAndEmptyStyleAddsNoHeading() {
        PersonalizationVO preferences = new PersonalizationVO();
        preferences.setReplyStyle("  用东北话回答，先给结论  ");
        assertEquals(PRODUCT_SECTIONS + "\n\n# User Personalization Preferences\n\n## Reply Style\n用东北话回答，先给结论",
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
        assertEquals(PRODUCT_SECTIONS + "\n\n# User Personalization Preferences\n\n## User Preferences and Custom Instructions\n只输出必要信息",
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
        assertFalse(prompt.contains("the commander's subSessionId is"), "无团队时不该出现主理人说法: " + prompt);
        assertFalse(prompt.contains("No other team members"));
        assertTrue(prompt.contains("Delivery Requirements"));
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
        assertTrue(soloReadOnly.contains("read-only permissions"), soloReadOnly);
        assertFalse(soloReadOnly.contains("Artifacts and verification records must be written to the workspace directory"), soloReadOnly);

        String teamReadOnly = builder.buildMemberPrompt(member, team, 500L, null, readOnlySpec);
        assertTrue(teamReadOnly.contains("nor write permissions"), teamReadOnly);
        assertFalse(teamReadOnly.contains("write artifacts and verification records to the workspace directory"), teamReadOnly);

        String writableSolo = builder.buildMemberPrompt(member, null, 500L, null, writableSpec);
        assertTrue(writableSolo.contains("Artifacts and verification records must be written to the workspace directory"), writableSolo);

        // Plan 语义（READ_ONLY_REVIEW）只把写工具塞进黑名单，静态清单里仍然保留：
        // 判据必须看黑名单，否则只读会话会被误判成可写并继续被要求写盘。
        ToolSpec planSpec = ToolSpec.builder()
                .toolList(List.of(ToolCatalog.READ_FILE, ToolCatalog.WRITE_FILE))
                .forbiddenTools(List.of(ToolCatalog.WRITE_FILE))
                .build();
        String planSolo = builder.buildMemberPrompt(member, null, 500L, null, planSpec);
        assertTrue(planSolo.contains("read-only permissions"), planSolo);
        assertFalse(planSolo.contains("Artifacts and verification records must be written to the workspace directory"), planSolo);
        String planTeam = builder.buildMemberPrompt(member, team, 500L, null, planSpec);
        assertTrue(planTeam.contains("nor write permissions"), planTeam);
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
