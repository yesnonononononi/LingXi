package com.summit.lx.workflow.application.acp;

import com.summit.lx.workflow.application.chat.RenderSyntaxPrompt;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 外部 ACP 首轮前缀：只放当前渲染语法与角色话术，空角色话术只剩渲染语法。 */
class ExternalAcpPromptComposerTest {

    private final ExternalAcpPromptComposer composer = new ExternalAcpPromptComposer();

    @Test
    void prefixIsRenderSyntaxPlusRolePrompt() {
        assertEquals(RenderSyntaxPrompt.SECTION + "\n\n你是外部执行体",
                composer.compose(new ExternalAcpPromptComposer.Request("  你是外部执行体  ")));
    }

    @Test
    void blankRolePromptLeavesRenderSyntaxOnly() {
        assertEquals(RenderSyntaxPrompt.SECTION, composer.compose(new ExternalAcpPromptComposer.Request(" \n ")));
        assertEquals(RenderSyntaxPrompt.SECTION, composer.compose(new ExternalAcpPromptComposer.Request(null)));
    }
}
