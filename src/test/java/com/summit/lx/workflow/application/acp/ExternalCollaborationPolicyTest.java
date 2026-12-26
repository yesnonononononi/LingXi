package com.summit.lx.workflow.application.acp;

import com.summit.lx.agent.application.vo.AgentVO;
import com.summit.lx.shared.model.AgentPermissionMode;
import com.summit.lx.user_configs.application.service.SettingsProvider;
import com.summit.lx.user_configs.application.vo.SettingsView;
import com.summit.lx.workflow.application.acp.ExternalTeamMcpRegistry.TeamMcpBinding;
import com.summit.lx.workflow.application.chat.ExecutionContext;
import com.summit.lx.workflow.application.chat.RuntimeContext;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 外部 ACP 协作判据单元测试：自动唤醒资格与可委派目录过滤的单一真源。
 */
class ExternalCollaborationPolicyTest {

    @Test
    void allowsExternalAutoWakeupFollowsSinglePredicateAcrossTeamAndSolo() {
        SettingsProvider settingsProvider = mock(SettingsProvider.class);
        ExternalCollaborationPolicy policy = new ExternalCollaborationPolicy(settingsProvider);

        RuntimeContext teamCommander = mock(RuntimeContext.class);
        when(teamCommander.isExternalTeamCommander()).thenReturn(true);
        RuntimeContext externalSolo = mock(RuntimeContext.class);
        when(externalSolo.isExternalTeamCommander()).thenReturn(false);
        when(externalSolo.isExternalGeneralDelegation()).thenReturn(true);
        RuntimeContext localRoot = mock(RuntimeContext.class);
        when(localRoot.isExternalTeamCommander()).thenReturn(false);
        when(localRoot.isExternalGeneralDelegation()).thenReturn(false);

        mockSubAgentMode(settingsProvider, false);
        assertTrue(policy.allowsExternalAutoWakeup(teamCommander), "外部团队指挥者不受 subAgentMode 影响");
        assertFalse(policy.allowsExternalAutoWakeup(externalSolo), "关闭 subAgentMode 时外部单聊不自动唤醒");
        assertFalse(policy.allowsExternalAutoWakeup(localRoot));

        mockSubAgentMode(settingsProvider, true);
        assertTrue(policy.allowsExternalAutoWakeup(externalSolo), "开启 subAgentMode 时外部单聊允许自动唤醒");
        assertFalse(policy.allowsExternalAutoWakeup(localRoot));
    }

    @Test
    void filterDelegatableTargetsExcludesSelfAndKeepsCatalogOrder() {
        AgentVO self = agent(300L, "Antigravity-Self");
        AgentVO worker = agent(301L, "Coder-Worker");

        assertEquals(List.of(301L), ids(ExternalCollaborationPolicy.filterDelegatableTargets(
                List.of(self, worker), 300L)), "调用者自身不得进入可委派名册");
        assertEquals(List.of(300L, 301L), ids(ExternalCollaborationPolicy.filterDelegatableTargets(
                List.of(self, worker), 999L)), "无自身命中时目录顺序保持不变");
        assertTrue(ExternalCollaborationPolicy.filterDelegatableTargets(List.of(self), 300L).isEmpty(),
                "排除自身后无目标必须返回空表");
        assertTrue(ExternalCollaborationPolicy.filterDelegatableTargets(null, 300L).isEmpty());
    }

    private static List<Long> ids(List<AgentVO> agents) {
        return agents.stream().map(AgentVO::getId).toList();
    }

    private static AgentVO agent(long id, String name) {
        AgentVO agent = new AgentVO();
        agent.setId(id);
        agent.setName(name);
        agent.setDelegatable(true);
        return agent;
    }

    private static void mockSubAgentMode(SettingsProvider provider, boolean enabled) {
        SettingsView view = mock(SettingsView.class);
        when(view.subAgentMode()).thenReturn(enabled);
        when(provider.current()).thenReturn(Optional.of(view));
    }
}
