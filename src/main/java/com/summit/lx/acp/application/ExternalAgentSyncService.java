package com.summit.lx.acp.application;

import com.summit.lx.acp.domain.AcpPeer;
import com.summit.lx.acp.domain.AcpPeerRepository;
import com.summit.lx.agent.domain.model.Agent;
import com.summit.lx.agent.domain.model.AgentKind;
import com.summit.lx.agent.domain.repository.AgentRepository;
import com.summit.lx.session.domain.repo.SessionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 外部 ACP 节点与统一 {@link Agent} 目录（{@link AgentKind#EXTERNAL}）的同步器。
 *
 * <p>{@link AcpPeer} 仍是外部连接进程配置的唯一真源；本服务在启动期与每次外部连接变更时，
 * 将其投影为 {@code kind = EXTERNAL} 的 {@link Agent} 记录，使会话执行体绑定、前端 {@code /agent}
 * 菜单等下游链路完全无感知，统一按 {@code agentId} 运作。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ExternalAgentSyncService implements ApplicationRunner {

    private final AcpPeerRepository acpPeerRepository;
    private final AgentRepository agentRepository;
    private final SessionRepository sessionRepository;

    @Override
    public void run(ApplicationArguments args) {
        for (AcpPeer peer : acpPeerRepository.findAll()) {
            try {
                syncPeer(peer.getPeerKey(), peer);
            } catch (Exception e) {
                log.warn("启动期对齐外部智能体失败: peerKey={}", peer.getPeerKey(), e);
            }
        }
    }

    /** 新增或更新外部 ACP 节点时同步对应的 {@link AgentKind#EXTERNAL} 记录。 */
    public void syncPeer(String previousPeerKey, AcpPeer peer) {
        if (peer == null || peer.getPeerKey() == null || peer.getPeerKey().isBlank()) {
            return;
        }
        Optional<Agent> existing = Optional.empty();
        if (previousPeerKey != null && !previousPeerKey.isBlank()) {
            existing = agentRepository.findByExternalPeerKey(previousPeerKey);
        }
        if (existing.isEmpty() && !peer.getPeerKey().equals(previousPeerKey)) {
            existing = agentRepository.findByExternalPeerKey(peer.getPeerKey());
        }
        if (existing.isPresent()) {
            Agent agent = existing.get();
            agent.syncExternalProfile(peer.getPeerKey(), peer.getName(), peer.getDescription(), peer.isEnabled());
            agentRepository.updateById(agent);
            return;
        }
        Agent created = Agent.builder()
                .kind(AgentKind.EXTERNAL)
                .externalPeerKey(peer.getPeerKey())
                .name(peer.getName() == null || peer.getName().isBlank() ? peer.getPeerKey() : peer.getName().trim())
                .description(peer.getDescription() == null ? "" : peer.getDescription().trim())
                .prompt("")
                .toolList(List.of())
                .requireSkills(List.of())
                .followDefaultModel(false)
                .followDefaultPermission(true)
                // 外部智能体的 delegatable 由同步器独占驱动（跟随 peer.isEnabled()），AgentServiceImpl#update 已拦截外部智能体手动修改。
                .delegatable(peer.isEnabled())
                .status(peer.isEnabled() ? Agent.STATUS_ENABLED : 0)
                .build();
        agentRepository.save(created);
    }

    /**
     * 删除外部 ACP 节点时的同步收尾：
     * 无历史会话引用时直接清理镜像记录；若仍被历史会话引用为执行体则置为禁用，避免历史会话执行体悬空。
     */
    public void removePeer(String peerKey) {
        if (peerKey == null || peerKey.isBlank()) {
            return;
        }
        agentRepository.findByExternalPeerKey(peerKey).ifPresent(agent -> {
            Map<Long, Long> refs = sessionRepository.countByExecutorAgents(List.of(agent.getId()));
            long bound = refs.getOrDefault(agent.getId(), 0L);
            if (bound > 0) {
                agent.syncExternalProfile(peerKey, agent.getName(), agent.getDescription(), false);
                agentRepository.updateById(agent);
            } else {
                agentRepository.delete(agent);
            }
        });
    }
}
