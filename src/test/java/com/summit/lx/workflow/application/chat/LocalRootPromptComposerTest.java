package com.summit.lx.workflow.application.chat;

import com.summit.core.agent.ToolSpec;
import com.summit.lx.personalization.application.vo.PersonalizationVO;
import com.summit.lx.personalization.domain.model.ReplyStylePreset;
import com.summit.lx.tools.application.port.ToolCatalog;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 本地根执行的系统提示词拼装：段落顺序、空段无分隔符、配置注入。 */
class LocalRootPromptComposerTest {

    /** 产品能力段：渲染语法 + 产品文档，顺序由 ProductPromptSections 定稿。 */
    private static final String PRODUCT_SECTIONS =
            RenderSyntaxPrompt.SECTION + "\n\n" + ProductDocsPrompt.SECTION + "\n\n" + DevEnvironmentPrompt.SECTION;

    /** 可写档：根提示词测试不关心记忆段，用显式可写清单代替「toolSpec 传 null」这种隐式默认。 */
    private static final ToolSpec WRITABLE_SPEC = ToolSpec.builder()
            .toolList(List.of(ToolCatalog.WRITE_FILE)).build();

    private static LocalRootPromptComposer.Request request(String agentPrompt, PersonalizationVO preferences) {
        return new LocalRootPromptComposer.Request(agentPrompt, preferences, null, WRITABLE_SPEC);
    }

    @Test
    void preferencesSitBetweenDefaultsAndTeamWithoutLosingMultilineInstructions() {
        PersonalizationVO preferences = new PersonalizationVO();
        preferences.setCommonAgentName(" 灵犀 ");
        preferences.setTitle(" 小林 ");
        preferences.setReplyStyle(ReplyStylePreset.DIRECT.getContent());
        preferences.setCustomInstruction(" 先给结论\n再说明证据 ");
        String prompt = new LocalRootPromptComposer("默认规则").compose(request("团队模式", preferences));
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
                new LocalRootPromptComposer("").compose(request(null, preferences)));

        preferences.setReplyStyle("");
        assertEquals(PRODUCT_SECTIONS, new LocalRootPromptComposer("").compose(request(null, preferences)));
    }

    @Test
    void emptyPreferencesAndDefaultStyleDoNotAddHeadingsOrSeparators() {
        PersonalizationVO preferences = new PersonalizationVO();
        preferences.setCommonAgentName(" \n ");
        preferences.setTitle("");
        preferences.setReplyStyle("");
        LocalRootPromptComposer composer = new LocalRootPromptComposer("默认规则");
        assertEquals("默认规则\n\n" + PRODUCT_SECTIONS + "\n\n团队模式", composer.compose(request("团队模式", preferences)));
        // 渲染语法是产品能力说明，与「全局规则/角色」是否为空无关：没有别的内容时它就是全部内容。
        assertEquals(PRODUCT_SECTIONS, new LocalRootPromptComposer("").compose(request(null, preferences)));
        preferences.setCustomInstruction("只输出必要信息");
        assertEquals(PRODUCT_SECTIONS + "\n\n# User Personalization Preferences\n\n## User Preferences and Custom Instructions\n只输出必要信息",
                new LocalRootPromptComposer("").compose(request(null, preferences)));
    }

    @Test
    void rootKeepsGlobalRulesBeforeRoleAndPreservesInternalNewlines() {
        LocalRootPromptComposer composer = new LocalRootPromptComposer("  全局规则\n第二条  ");
        assertEquals("全局规则\n第二条\n\n" + PRODUCT_SECTIONS + "\n\n角色提示", composer.compose(request("  角色提示  ", null)));
        assertEquals("全局规则\n第二条\n\n" + PRODUCT_SECTIONS + "\n\n另一个角色", composer.compose(request("另一个角色", null)));
    }

    @Test
    void emptySectionsDoNotLeaveSeparators() {
        LocalRootPromptComposer configured = new LocalRootPromptComposer(" 全局规则 ");
        assertEquals("全局规则\n\n" + PRODUCT_SECTIONS, configured.compose(request(null, null)));
        assertEquals("全局规则\n\n" + PRODUCT_SECTIONS, configured.compose(request(" \n ", null)));

        LocalRootPromptComposer empty = new LocalRootPromptComposer(null);
        assertEquals(PRODUCT_SECTIONS + "\n\n角色提示", empty.compose(request(" 角色提示 ", null)));
        assertEquals(PRODUCT_SECTIONS, empty.compose(request(null, null)));
        assertEquals(PRODUCT_SECTIONS, new LocalRootPromptComposer(" \n ").compose(request(" \n ", null)));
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
            context.register(LocalRootPromptComposer.class);
            context.register(ProductPromptSections.class);
            context.register(RenderSyntaxPrompt.class);
            context.register(ProductDocsPrompt.class);
            context.register(DevEnvironmentPrompt.class);
            context.register(BundledPythonPrompt.class);
            context.registerBean(ProjectMemoryPrompt.class, () -> (workspace, toolSpec) -> "");
            context.refresh();
            assertEquals("配置规则\n\n" + PRODUCT_SECTIONS + "\n\n角色提示",
                    context.getBean(LocalRootPromptComposer.class).compose(request("角色提示", null)));
        }
    }
}
