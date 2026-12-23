package com.summit.dp.user_configs;

import com.summit.dp.shared.model.AgentPermissionMode;
import com.summit.dp.user_configs.application.vo.SettingsView;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 权限档位的口径：四档全可选，各自放行哪些能力。
 */
class SandboxAccessModeTest {

    @Test
    @DisplayName("四档全可选：只读访问也能配在 Agent 记录上，只是不放行终端、写与计划工具")
    void readOnlyReviewIsASelectableTier() {
        assertEquals(AgentPermissionMode.READ_ONLY_REVIEW, AgentPermissionMode.parseStrict("read_only_review"));
        assertFalse(AgentPermissionMode.READ_ONLY_REVIEW.allowsTerminalTools());
        assertFalse(AgentPermissionMode.READ_ONLY_REVIEW.allowsWriteTools());
        assertFalse(AgentPermissionMode.READ_ONLY_REVIEW.allowsPlanTools(), "只读访问不出方案卡与提问卡");
        assertTrue(AgentPermissionMode.DEFAULT.allowsPlanTools(), "默认档（审批模式）的计划工具照旧可用");
    }

    @Test
    @DisplayName("严格解析：空白表示未指定，未知档位当场拒（Agent 权限档位入参用）")
    void strictParseRejectsUnknownValues() {
        assertNull(AgentPermissionMode.parseStrict(null), "空白表示不改该维");
        assertNull(AgentPermissionMode.parseStrict("  "));
        assertEquals(AgentPermissionMode.DELEGATED_APPROVAL, AgentPermissionMode.parseStrict("delegated_approval"));
        assertThrows(IllegalArgumentException.class,
                () -> AgentPermissionMode.parseStrict("TURBO"));
    }

    @Test
    @DisplayName("设置投影只带运行所需字段：默认配置可正常投影出视图")
    void defaultSettingsProjectToView() {
        SettingsView view = SettingsView.builder().modelId(42L).reasoningEffort("high").teamSize(10).build();

        assertEquals(42L, view.modelId());
        assertEquals("high", view.reasoningEffort());
        assertEquals(10, view.teamSize());
    }
}
