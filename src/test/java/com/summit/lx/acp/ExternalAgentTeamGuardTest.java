package com.summit.lx.acp;

import com.summit.lx.acp.application.AcpPeerRegistryService;
import com.summit.lx.acp.application.AcpPeerRegistryService.PeerView;
import com.summit.lx.acp.application.AcpPeerRegistryService.SavePeerCommand;
import com.summit.lx.acp.application.ExternalAgentSyncService;
import com.summit.lx.acp.application.port.AcpClient;
import com.summit.lx.acp.domain.AcpPeerRepository;
import com.summit.lx.acp.infrastructure.JsonAcpPeerRepository;
import com.summit.lx.agent.application.port.TeamMembershipQuery;
import com.summit.lx.agent.domain.model.Agent;
import com.summit.lx.agent.domain.repository.AgentRepository;
import com.summit.lx.session.domain.repo.SessionRepository;
import com.summit.lx.shared.exception.ClientException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 外部 ACP 智能体的团队归属保护：删节点前必须与普通智能体同一口径被团队拦住。
 */
class ExternalAgentTeamGuardTest {

    @TempDir
    Path tempDir;

    private static ExternalAgentSyncService syncService(AgentRepository agentRepository,
                                                        TeamMembershipQuery teamMembershipQuery) {
        return new ExternalAgentSyncService(mock(AcpPeerRepository.class), agentRepository,
                mock(SessionRepository.class), teamMembershipQuery);
    }

    @Test
    @DisplayName("仍是团队成员的镜像智能体：拒绝文案点名团队")
    void teamMemberIsRejectedWithTeamNames() {
        AgentRepository agentRepository = mock(AgentRepository.class);
        TeamMembershipQuery teamMembershipQuery = mock(TeamMembershipQuery.class);
        when(agentRepository.findByExternalPeerKey("gemini"))
                .thenReturn(Optional.of(Agent.builder().id(5L).name("Gemini CLI").build()));
        when(teamMembershipQuery.teamNamesByAgentIds(List.of(5L)))
                .thenReturn(Map.of(5L, List.of("甲队", "乙队")));

        ClientException error = assertThrows(ClientException.class,
                () -> syncService(agentRepository, teamMembershipQuery).assertNotInTeams("gemini"));

        assertTrue(error.getMessage().contains("甲队、乙队"), "文案要点名全部挡住它的团队：" + error.getMessage());
    }

    @Test
    @DisplayName("没有团队归属的外部智能体：放行")
    void unboundPeerPasses() {
        AgentRepository agentRepository = mock(AgentRepository.class);
        TeamMembershipQuery teamMembershipQuery = mock(TeamMembershipQuery.class);
        when(agentRepository.findByExternalPeerKey("gemini"))
                .thenReturn(Optional.of(Agent.builder().id(5L).name("Gemini CLI").build()));
        when(teamMembershipQuery.teamNamesByAgentIds(List.of(5L))).thenReturn(Map.of());

        assertDoesNotThrow(() -> syncService(agentRepository, teamMembershipQuery).assertNotInTeams("gemini"));
    }

    @Test
    @DisplayName("被团队挡住时节点原样留着，连会话也不清")
    void blockedDeleteLeavesPeerIntact() {
        JsonAcpPeerRepository repository = new JsonAcpPeerRepository(tempDir.resolve("acp-peers.json").toString());
        ExternalAgentSyncService sync = mock(ExternalAgentSyncService.class);
        AcpClient acpClient = mock(AcpClient.class);
        AcpPeerRegistryService registry = new AcpPeerRegistryService(repository, acpClient, sync);
        PeerView created = registry.create(new SavePeerCommand("codex", "Codex", "npx", List.of("codex-acp"),
                Map.of(), "Codex CLI", null, "AUTO_APPROVE", true));
        doThrow(new ClientException("「Codex」仍是团队「甲队」的成员")).when(sync).assertNotInTeams(anyString());

        assertThrows(ClientException.class, () -> registry.delete(created.id()));

        assertEquals(1, repository.findAll().size(), "被团队挡下时节点不得被删，用户移出团队后要能重试");
    }
}
