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
import java.util.LinkedHashSet;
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
            if (team == null) {
                continue;
            }
            // 指挥者也算归属：历史数据里可能出现指挥者不在成员关联记录里的团队，
            // 删掉那个 Agent 同样会把团队指到一个不存在的执行身份上。
            Set<Long> involved = new LinkedHashSet<>();
            if (team.getCommanderAgentId() != null) {
                involved.add(team.getCommanderAgentId());
            }
            if (team.getMembers() != null) {
                for (TeamMember member : team.getMembers()) {
                    if (member != null && member.agentId() != null) {
                        involved.add(member.agentId());
                    }
                }
            }
            involved.retainAll(wanted);
            if (involved.isEmpty()) {
                continue;
            }
            // 以集合去重，同一团队对一个 Agent 只会出现一次；无名的历史记录不能拼成字面量 null。
            String name = team.getName() == null ? "#" + team.getId() : team.getName();
            for (Long id : involved) {
                teamNames.computeIfAbsent(id, key -> new ArrayList<>()).add(name);
            }
        }
        return teamNames;
    }
}
