package com.summit.lx.session.application.service;

import com.summit.lx.acp.application.AcpPeerRegistryService;
import com.summit.lx.acp.domain.AcpPeer;
import com.summit.lx.agent.domain.model.Agent;
import com.summit.lx.agent.domain.repository.AgentRepository;
import com.summit.lx.session.domain.model.Session;
import com.summit.lx.session.domain.model.SessionExecutionBinding;
import com.summit.lx.team.application.service.TeamService;
import com.summit.lx.team.application.vo.TeamVO;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Objects;
import java.util.Optional;

/**
 * 会话外部 ACP 执行体解析器：统一判定「一条会话（或一组执行绑定）是否由外部 ACP 智能体驱动」，
 * 并解析出可委派的 {@link AcpPeer}，供换绑门禁、原生分叉与侧栏会话共用。
 */
@Component
public class SessionExternalAgentResolver {

    private final AgentRepository agentRepository;
    private final TeamService teamService;
    private final AcpPeerRegistryService acpPeerRegistryService;

    @Autowired
    public SessionExternalAgentResolver(AgentRepository agentRepository,
                                        TeamService teamService,
                                        @Autowired(required = false) AcpPeerRegistryService acpPeerRegistryService) {
        this.agentRepository = agentRepository;
        this.teamService = teamService;
        this.acpPeerRegistryService = acpPeerRegistryService;
    }

    /** 解析会话当前生效的执行智能体（子会话取归属 agentId，团队取指挥者，单聊取 executorAgentId）。 */
    public Optional<Agent> resolveEffectiveAgent(Session session) {
        if (session == null) {
            return Optional.empty();
        }
        if (session.isSubSession()) {
            return findAgent(session.getAgentId());
        }
        return resolveEffectiveAgent(session.getTeamId(), session.getExecutorAgentId());
    }

    /** 解析一组根会话执行绑定对应的实际生效智能体。 */
    public Optional<Agent> resolveEffectiveAgent(Long teamId, Long executorAgentId) {
        if (teamId != null && teamService != null) {
            TeamVO team = teamService.findById(teamId).getData();
            if (team != null && team.getCommanderAgentId() != null) {
                return findAgent(team.getCommanderAgentId());
            }
        }
        return findAgent(executorAgentId);
    }

    /** 判定会话是否由外部 ACP 智能体驱动。 */
    public boolean isExternalSession(Session session) {
        return resolveEffectiveAgent(session).map(Agent::isExternal).orElse(false);
    }

    /** 判定一组执行绑定是否由外部 ACP 智能体驱动。 */
    public boolean isExternalBinding(Long teamId, Long executorAgentId) {
        return resolveEffectiveAgent(teamId, executorAgentId).map(Agent::isExternal).orElse(false);
    }

    /**
     * 换绑门禁：正式会话（非草稿）涉及外部 ACP 的换绑一律拒结。
     *
     * <p>外部 ACP 的远端上下文按 (会话, 节点) 绑定，原地换驱动会让会话揣着别人的远端历史；
     * 草稿尚无远端指针，可以自由切换。同值换绑（下拉重复选同一个）不拦。</p>
     */
    public void requireBindingSwitchAllowed(Session session, SessionExecutionBinding target) {
        if (session == null || target == null || session.getDraftKey() != null) {
            return;
        }
        boolean unchanged = Objects.equals(session.getTeamId(), target.teamId())
                && Objects.equals(session.getExecutorAgentId(), target.executorAgentId());
        if (unchanged) {
            return;
        }
        if (isExternalBinding(session.getTeamId(), session.getExecutorAgentId())
                || isExternalBinding(target.teamId(), target.executorAgentId())) {
            throw new com.summit.lx.shared.exception.ClientException("外部 ACP 会话绑定独立上下文，请新建会话切换智能体");
        }
    }

    /**
     * 解析外部 ACP 会话对应的可委派 {@link AcpPeer}；非外部会话返回空，外部节点不可用时按节点门禁抛业务异常。
     */
    public Optional<AcpPeer> resolveExternalPeer(Session session) {
        Optional<Agent> external = resolveEffectiveAgent(session).filter(Agent::isExternal);
        if (external.isEmpty()) {
            return Optional.empty();
        }
        if (acpPeerRegistryService == null) {
            throw new com.summit.lx.shared.exception.ClientException("外部 ACP 服务未就绪");
        }
        return Optional.of(acpPeerRegistryService.requireDelegatable(external.get().getExternalPeerKey()));
    }

    private Optional<Agent> findAgent(Long agentId) {
        if (agentId == null || agentRepository == null) {
            return Optional.empty();
        }
        return agentRepository.findById(agentId);
    }
}
