package com.summit.lx.team.application.service.impl;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.summit.ddd.application.vo.PageResult;
import com.summit.ddd.application.vo.Result;
import com.summit.lx.agent.application.service.AgentService;
import com.summit.lx.agent.application.vo.AgentVO;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.team.application.command.TeamAgentCommand;
import com.summit.lx.team.application.command.TeamCommand;
import com.summit.lx.team.application.service.TeamService;
import com.summit.lx.team.application.vo.TeamAgentVO;
import com.summit.lx.team.application.vo.TeamVO;
import com.summit.lx.team.domain.model.Team;
import com.summit.lx.team.domain.model.TeamMember;
import com.summit.lx.team.domain.repository.TeamRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Team 应用层服务实现 */
@Service
@RequiredArgsConstructor
@Slf4j
public class TeamServiceImpl implements TeamService {

    private final TeamRepository repository;
    private final TeamValidator validator;
    private final AgentService agentService;

    @Override
    public Result<TeamVO> findById(Long id) {
        if (id == null)
            throw new ClientException("id is null");
        Team model = repository.findById(id)
                .orElseThrow(() -> new ClientException("id 对应数据不存在: " + id));
        return Result.success(toVO(model, agentMapOf(List.of(model))));
    }

    @Override
    public Result<PageResult<TeamVO>> findPage(Integer page, Integer pageSize) {
        int current = page == null ? 1 : Math.max(page, 1);
        int size = pageSize == null ? 10 : Math.max(pageSize, 1);
        IPage<Team> pageResult = repository.queryByPage(current, size);
        List<Team> records = pageResult.getRecords();
        Map<Long, AgentVO> agentMap = agentMapOf(records);
        PageResult<TeamVO> result = new PageResult<>(pageResult.getCurrent(), pageResult.getSize(),
                pageResult.getTotal(), records.stream().map(team -> toVO(team, agentMap)).toList());
        return Result.success(result);
    }

    @Override
    public Result<Void> add(TeamCommand command) {
        String error = validator.validateForCreate(command);
        if (error != null) throw new ClientException(error);
        repository.save(toModel(command));
        return Result.success();
    }

    @Override
    public Result<Void> update(TeamCommand command) {
        String error = validator.validateForUpdate(command);

        if (error != null) throw new ClientException(error);

        Team model = repository.findById(command.getId())
                .orElseThrow(() -> new ClientException("id 对应数据不存在: " + command.getId()));

        model = update(command, model);

        repository.updateById(model);
        return Result.success();
    }

    @Override
    public Result<Void> delById(Long id) {
        if (id == null)
            throw new ClientException("id is null");
        repository.findById(id).ifPresent(repository::delete);
        return Result.success();
    }

    @Override
    public Result<List<TeamVO>> queryIn(Collection<Long> ids) {
        if (ids == null || ids.isEmpty())
            return Result.success(List.of());
        List<Team> teams = repository.findList(ids).stream().toList();
        Map<Long, AgentVO> agentMap = agentMapOf(teams);
        return Result.success(teams.stream().map(team -> toVO(team, agentMap)).toList());
    }


    public Team update(TeamCommand command,Team team){
        if(command.getTeamAgents() != null && !command.getTeamAgents().isEmpty())
            team.changeMembers(toMembers(command.getTeamAgents()), validator.resolveMaxMemberSize());
        if(command.getCommanderAgentId() != null) team.changeCommanderAgentId(command.getCommanderAgentId());
        if(command.getName() != null) team.changeName(command.getName());
        if(command.getDescription() != null) team.changeDescription(command.getDescription());
        if(command.getRules() != null) team.changeRules(command.getRules());
        if(command.getAvatar() != null) team.changeAvatar(command.getAvatar());
        return team;
    }




    /** 一次性批量拉取涉及的 Agent，避免按团队逐个查询 */
    private Map<Long, AgentVO> agentMapOf(Collection<Team> teams) {
        List<Long> ids = teams.stream()
                .filter(Objects::nonNull)
                .map(Team::getMembers)
                .filter(Objects::nonNull)
                .flatMap(Collection::stream)
                .filter(Objects::nonNull)
                .map(TeamMember::agentId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (ids.isEmpty()) return Map.of();
        List<AgentVO> agents = agentService.queryIn(ids).getData();
        if (agents == null) return Map.of();
        return agents.stream()
                .filter(agent -> agent != null && agent.getId() != null)
                .collect(Collectors.toMap(AgentVO::getId, Function.identity(), (a, b) -> a));
    }

    private TeamVO toVO(Team model, Map<Long, AgentVO> agentMap) {
        return TeamVO.builder()
                .id(model.getId())
                .name(model.getName())
                .commanderName(model.getCommanderAgentId() == null ? null : agentMap.get(model.getCommanderAgentId()) == null ? null : agentMap.get(model.getCommanderAgentId()).getName())
                .commanderAgentId(model.getCommanderAgentId())
                .teamAgents(toTeamAgents(model.getMembers(), agentMap))
                .description(model.getDescription())
                .rules(model.getRules())
                .avatar(model.getAvatar())
                .build();
    }

    /** 关联记录 → 视图：Agent 已被删除的记录整条剔除，界面看不到也改不了这条悬空关系。 */
    private List<TeamAgentVO> toTeamAgents(List<TeamMember> members, Map<Long, AgentVO> agentMap) {
        if (members == null) return List.of();
        return members.stream()
                .filter(Objects::nonNull)
                .map(member -> TeamAgentVO.builder()
                        .agentId(member.agentId())
                        .responsibility(member.responsibility())
                        .agent(agentMap.get(member.agentId()))
                        .build())
                .filter(agent -> agent.getAgent() != null)
                .toList();
    }

    private List<TeamMember> toMembers(List<TeamAgentCommand> teamAgents) {
        if (teamAgents == null) return List.of();
        return teamAgents.stream()
                .filter(Objects::nonNull)
                .map(agent -> new TeamMember(agent.getAgentId(), agent.getResponsibility()))
                .toList();
    }

    private Team toModel(TeamCommand command) {
         return Team.builder()
                .id(command.getId())
                .name(command.getName())
                 .description(command.getDescription())
                 .rules(command.getRules())
                 .avatar(command.getAvatar())
                .commanderAgentId(command.getCommanderAgentId())
                .members(toMembers(command.getTeamAgents()))
                .build();
    }
}
