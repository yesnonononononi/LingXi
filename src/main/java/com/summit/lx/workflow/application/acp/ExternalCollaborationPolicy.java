package com.summit.lx.workflow.application.acp;

import com.summit.lx.agent.application.vo.AgentVO;
import com.summit.lx.user_configs.application.service.SettingsProvider;
import com.summit.lx.user_configs.application.vo.SettingsView;
import com.summit.lx.workflow.application.chat.RuntimeContext;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 通用子代理委派的统一判据：开关读取、外部根会话自动唤醒资格与可委派目录过滤。
 *
 * <p>与 {@link ExternalCollaborationBootstrapFactory} 分开存放：判据只依赖设置读取，
 * 脱离团队、代理目录与 ACP 节点探测也能单独成立；装配需要的那几样协作者留在工厂里。</p>
 */
@Component
public class ExternalCollaborationPolicy {

    private final SettingsProvider settingsProvider;

    public ExternalCollaborationPolicy(SettingsProvider settingsProvider) {
        this.settingsProvider = settingsProvider;
    }

    /** 全局通用子代理委派开关：设置行未配置时按关闭处理，与 {@code UserConfig#DEFAULT_SUB_AGENT_MODE} 同源。 */
    public boolean subAgentModeEnabled() {
        return settingsProvider.current().map(SettingsView::subAgentMode).orElse(false);
    }

    /**
     * 外部根会话是否允许在子代理完工后自动唤醒/续跑：
     * 团队指挥者恒允许，外部单聊根会话仅在开启 {@code subAgentMode} 时允许。
     */
    public boolean allowsExternalAutoWakeup(RuntimeContext context) {
        return context.isExternalTeamCommander()
                || (context.isExternalGeneralDelegation() && subAgentModeEnabled());
    }

    /** 从通用可委派目录中排除调用者自身：本地单聊与外部单聊共用同一过滤口径。 */
    public static List<AgentVO> filterDelegatableTargets(List<AgentVO> allTargets, Long selfAgentId) {
        if (allTargets == null || allTargets.isEmpty()) {
            return List.of();
        }
        return allTargets.stream()
                .filter(agent -> agent != null && (selfAgentId == null || !selfAgentId.equals(agent.getId())))
                .toList();
    }
}
