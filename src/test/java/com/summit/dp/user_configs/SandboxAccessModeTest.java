package com.summit.dp.user_configs;

import com.summit.dp.user_configs.application.policy.AgentPermissionMode;
import com.summit.dp.user_configs.application.vo.SettingsView;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 权限档位的口径：可选档位集合与只读收口。
 */
class SandboxAccessModeTest {

    @Test
    @DisplayName("可选档位与只读收口：只读审阅不出现在菜单里，只由只读意图收口出来")
    void selectableModesAndReadOnlyResolution() {
        assertEquals(
                List.of(AgentPermissionMode.APPROVAL_REQUIRED, AgentPermissionMode.DELEGATED_APPROVAL,
                        AgentPermissionMode.FULL_ACCESS),
                AgentPermissionMode.selectableModes()
        );
        assertFalse(AgentPermissionMode.READ_ONLY_REVIEW.isVisibleInSessionMenu());
        assertEquals(AgentPermissionMode.READ_ONLY_REVIEW,
                AgentPermissionMode.resolveEffective(AgentPermissionMode.FULL_ACCESS, true));
        assertEquals(AgentPermissionMode.DELEGATED_APPROVAL,
                AgentPermissionMode.resolveEffective(AgentPermissionMode.DELEGATED_APPROVAL, false));
        assertEquals(AgentPermissionMode.DEFAULT,
                AgentPermissionMode.resolveEffective(null, false), "未配置一律取默认档");
    }

    @Test
    @DisplayName("严格解析：只读审阅与未知档位都拒绝（全局档位入参用）")
    void strictParseRejectsNonSelectableValues() {
        assertNull(AgentPermissionMode.parseSelectableStrict(null), "空白表示不改该维");
        assertNull(AgentPermissionMode.parseSelectableStrict("  "));
        assertEquals(AgentPermissionMode.DELEGATED_APPROVAL, AgentPermissionMode.parseSelectableStrict("delegated_approval"));
        assertThrows(IllegalArgumentException.class,
                () -> AgentPermissionMode.parseSelectableStrict(AgentPermissionMode.READ_ONLY_REVIEW.name()));
        assertThrows(IllegalArgumentException.class,
                () -> AgentPermissionMode.parseSelectableStrict("TURBO"));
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
