package com.summit.dp.agentflow;

import com.summit.dp.agentflow.application.command.WorkflowRequirementCommand;
import com.summit.dp.agentflow.domain.model.WorkflowRequirement;
import com.summit.dp.shared.exception.ClientException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 运行需求描述的口径验证：必填与归一只有一份判据，节点输入与裁判共用同一段渲染。
 *
 * <p>只压三件容易做错的事：缺目标不许启动、空白选填项不许冒充「填过」、空选填项不许渲染成空段。</p>
 */
class WorkflowRequirementTest {

    @Test
    @DisplayName("需求描述必填：空白目标当场拒绝，附件清单去空去空白")
    void goalIsRequiredAndAttachmentsAreNormalized() {
        ClientException blank = assertThrows(ClientException.class,
                () -> new WorkflowRequirement("   ", null, null, null, null));
        assertEquals("需求描述不能为空", blank.getMessage());

        WorkflowRequirement requirement = new WorkflowRequirement(" 补登录审计 ", " ", null, " 不引第三方库 ",
                Arrays.asList(" docs/auth.md ", null, "  ", "docs/login.png"));
        assertEquals("补登录审计", requirement.goal(), "目标去掉首尾空白后存下");
        assertEquals(List.of("docs/auth.md", "docs/login.png"), requirement.attachments(),
                "附件清单只留非空项并去掉首尾空白");
        assertNull(new WorkflowRequirementCommand("补登录审计", "  ", "", null, null).toRequirement().scope(),
                "空白选填项归一成未填写，不能冒充填过");
    }

    @Test
    @DisplayName("需求段落：空选填项不出段，附件逐行列路径")
    void promptBlockSkipsBlankSectionsAndListsAttachments() {
        WorkflowRequirement minimal = new WorkflowRequirement("补登录审计", null, null, "  ", null);
        String block = minimal.toPromptBlock();
        assertTrue(block.startsWith("【用户需求】"), "段落头固定，节点与裁判靠它认段落边界: " + block);
        assertTrue(block.contains("补登录审计"));
        assertFalse(block.contains("影响范围"), "未填写的影响范围不该渲染成空段: " + block);
        assertFalse(block.contains("附件"), "没有附件时不该出现附件段落: " + block);

        WorkflowRequirement full = new WorkflowRequirement("补登录审计", "登录模块", "审计日志", "不引第三方库",
                List.of("docs/auth.md", "docs/login.png"));
        String fullBlock = full.toPromptBlock();
        assertTrue(fullBlock.contains("影响范围：登录模块"), fullBlock);
        assertTrue(fullBlock.contains("期望产出：审计日志"), fullBlock);
        assertTrue(fullBlock.contains("约束条件：不引第三方库"), fullBlock);
        assertTrue(fullBlock.contains("\n- docs/auth.md"), fullBlock);
        assertTrue(fullBlock.contains("\n- docs/login.png"), fullBlock);
    }
}
