package com.summit.lx.workflow.application.chat;

import com.summit.lx.agent.application.service.AgentService;
import com.summit.lx.agent.application.vo.AgentVO;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.model.AgentPermissionMode;
import com.summit.lx.shared.vo.SessionVO;
import com.summit.lx.team.application.service.TeamService;
import com.summit.lx.team.application.vo.TeamVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 执行体身份与真实权限档位的共享解析器。
 *
 * <p>供请求受理（{@link RequestPreparer}）与计划获批解禁（{@code PlanApprovalPermissionReloader}）
 * 共用同一份判据，避免两处各维护一份解析规则而漂移。本类只负责解析「配置上的真实档位」，
 * {@code /plan} 轮次的临时只读收口仍只属于 {@link RequestPreparer}。</p>
 */
@Component
@RequiredArgsConstructor
public class ExecutorPermissionResolver {

    private final AgentService agentService;
    private final TeamService teamService;

    /**
     * 解析结果：本轮执行体 Agent ID 与配置上的真实权限档位。
     *
     * @param agentId        团队指挥者 / 会话绑定执行体 / 内置默认智能体；团队未绑定指挥者时可为 {@code null}
     * @param permissionMode 真实权限档位（非空）
     */
    public record ResolvedExecutor(Long agentId, AgentPermissionMode permissionMode) {
    }

    /**
     * 解析会话对应的执行体与真实权限档位。
     *
     * <p>身份优先级：团队指挥者 &gt; 会话 {@code executorAgentId} &gt; 内置默认智能体。
     * 档位优先级：显式覆写（如定时任务） &gt; 执行体自定义档位 &gt; 默认智能体档位（全局权限）。</p>
     *
     * @param session      会话视图；为空表示尚未建会话，按内置默认智能体处理
     * @param overrideMode 可选的任务级档位覆写；为空时按执行体记录解析
     * @return 执行体与真实权限档位
     */
    public ResolvedExecutor resolve(SessionVO session, AgentPermissionMode overrideMode) {
        Long agentId;
        if (session != null && session.getTeamId() != null) {
            TeamVO team = teamService.findById(session.getTeamId()).getData();
            if (team == null) {
                throw new ClientException("未找到指定的团队: " + session.getTeamId());
            }
            // 团队没绑指挥者时留空，由编排器按「团队未指定指挥者」拒掉，不替它塞默认智能体。
            agentId = team.getCommanderAgentId();
        } else {
            Long bound = session == null ? null : session.getExecutorAgentId();
            agentId = bound != null ? bound : agentService.defaultAgent().getId();
        }
        AgentPermissionMode mode = overrideMode != null ? overrideMode : resolvePermissionForAgent(agentId);
        return new ResolvedExecutor(agentId, mode);
    }

    /**
     * 按 Agent ID 解析其生效的真实权限档位：自身未自定义（跟随默认档位）时继承内置默认智能体的档位。
     *
     * @param agentId 执行体 Agent ID；为空时回落默认档位
     * @return 真实权限档位（非空）
     */
    public AgentPermissionMode resolvePermissionForAgent(Long agentId) {
        if (agentId == null) {
            return AgentPermissionMode.DEFAULT;
        }
        AgentVO agent = agentService.findById(agentId).getData();
        if (agent == null) {
            throw new ClientException("未找到指定的 Agent: " + agentId);
        }
        AgentPermissionMode own = AgentPermissionMode.ownMode(agent.getPermissionMode(),
                agent.getFollowDefaultPermission());
        return own != null ? own : defaultAgentPermissionMode();
    }

    /**
     * 默认智能体的档位（全局权限）：根执行未自定义档位时继承它。
     *
     * <p>默认智能体不允许跟随默认档位（领域层拒绝），回落到 {@link AgentPermissionMode#DEFAULT}
     * 只兜住被手改过的记录。</p>
     */
    private AgentPermissionMode defaultAgentPermissionMode() {
        AgentVO defaultAgent = agentService.defaultAgent();
        AgentPermissionMode own = AgentPermissionMode.ownMode(defaultAgent.getPermissionMode(),
                defaultAgent.getFollowDefaultPermission());
        return own == null ? AgentPermissionMode.DEFAULT : own;
    }
}
