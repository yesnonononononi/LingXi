package com.summit.lx.team.application.service.impl;

import com.summit.lx.agent.application.port.TeamMembershipQuery;
import com.summit.lx.team.domain.model.Team;
import com.summit.lx.team.domain.model.TeamMember;
import com.summit.lx.team.domain.repository.TeamRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 团队归属查询的团队侧实现：直接按仓储全量成员关联记录反查，不按 id 建反向索引。 */
@Component
@RequiredArgsConstructor
public class TeamMembershipQueryImpl implements TeamMembershipQuery {

    private final TeamRepository repository;

    @Override
    public Map<Long, List<String>> teamNamesByAgentIds(Collection<Long> agentIds) {
        if (agentIds == null || agentIds.isEmpty()) {
            return Map.of();
        }
        Set<Long> wanted = new HashSet<>(agentIds);
        Map<Long, List<String>> teamNames = new HashMap<>();
        for (Team team : repository.findAll()) {
            if (team == null || team.getMembers() == null) {
                continue;
            }
            for (TeamMember member : team.getMembers()) {
                if (member != null && wanted.contains(member.agentId())) {
                    teamNames.computeIfAbsent(member.agentId(), id -> new ArrayList<>()).add(team.getName());
                }
            }
        }
        return teamNames;
    }
}
