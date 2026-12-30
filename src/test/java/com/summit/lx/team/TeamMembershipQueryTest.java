package com.summit.lx.team;

import com.summit.lx.team.application.service.impl.TeamMembershipQueryImpl;
import com.summit.lx.team.domain.model.Team;
import com.summit.lx.team.domain.model.TeamMember;
import com.summit.lx.team.domain.repository.TeamRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 团队归属反查：删除 Agent 前「它还是不是某个团队的人」的唯一判据。
 */
class TeamMembershipQueryTest {

    private final TeamRepository repository = mock(TeamRepository.class);
    private final TeamMembershipQueryImpl query = new TeamMembershipQueryImpl(repository);

    @Test
    @DisplayName("指挥者不在成员关联记录里的历史团队，也算作该 Agent 的归属")
    void commanderOutsideMembersStillCounts() {
        when(repository.findAll()).thenReturn(List.of(Team.builder()
                .id(1L).name("甲队").commanderAgentId(9L).members(List.of()).build()));

        assertEquals(Map.of(9L, List.of("甲队")), query.teamNamesByAgentIds(List.of(9L)));
    }

    @Test
    @DisplayName("重复成员只报一次团队名，无名团队不拼出字面量 null")
    void duplicatedMemberAndMissingNameAreHandled() {
        when(repository.findAll()).thenReturn(List.of(Team.builder()
                .id(3L)
                .members(List.of(new TeamMember(7L, null), new TeamMember(7L, "重复行"), new TeamMember(8L, null)))
                .build()));

        assertEquals(Map.of(7L, List.of("#3"), 8L, List.of("#3")), query.teamNamesByAgentIds(List.of(7L, 8L)));
    }

    @Test
    @DisplayName("同一 Agent 散在多个团队：按团队顺序全列出来")
    void agentInSeveralTeamsListsEveryTeam() {
        when(repository.findAll()).thenReturn(List.of(
                Team.builder().id(1L).name("甲队").members(List.of(new TeamMember(7L, null))).build(),
                Team.builder().id(2L).name("乙队").members(List.of(new TeamMember(7L, "QA"))).build()));

        assertEquals(Map.of(7L, List.of("甲队", "乙队")), query.teamNamesByAgentIds(List.of(7L)));
    }
}
