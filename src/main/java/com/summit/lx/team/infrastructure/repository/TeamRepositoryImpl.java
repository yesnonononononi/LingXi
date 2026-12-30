package com.summit.lx.team.infrastructure.repository;

import com.summit.ddd.infrastructure.repository.json.AbstractJsonRepository;
import com.summit.lx.team.domain.model.Team;
import com.summit.lx.team.domain.model.TeamMember;
import com.summit.lx.team.domain.repository.TeamRepository;
import com.summit.lx.team.infrastructure.persistence.po.TeamPO;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Repository;

import java.nio.file.Path;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Objects;

/**
 * Team 仓储：JSON 文件存储（{@code teams.json}），库内 {@code team} 表已由 V45 退休。
 *
 * <p>成员落成 {@code teamAgents} 关联记录；历史文件的格式差异（{@code agentIds} 逗号串、
 * 已退休的 {@code status} 列、坏时间戳）由 {@link TeamConfigMigration} 在构造期一次性消费，
 * 仓储本身只认新结构。</p>
 */
@Repository
public class TeamRepositoryImpl extends AbstractJsonRepository<Team, TeamPO>
        implements TeamRepository {

    public TeamRepositoryImpl(
            @Value("${lingxi.config.team.path:${user.home}/.lingxi/config/teams.json}") String path) {
        this(Path.of(path));
    }

    private TeamRepositoryImpl(Path path) {
        super(path, TeamPO.class);
        // 必须在任何读取之前：新 PO 已不认 legacy 键，读旧文件会在反序列化上直接失败。
        new TeamConfigMigration(path).migrateIfNeeded();
    }

    @Override
    protected Long resolveId(TeamPO po) {
        return po.getId();
    }

    @Override
    protected TeamPO prepareInsert(TeamPO po, long id) {
        Instant now = Instant.now();
        return po.toBuilder()
                .id(id)
                .createTime(po.getCreateTime() == null ? now : po.getCreateTime())
                .updateTime(now)
                .build();
    }

    @Override
    protected TeamPO prepareUpdate(TeamPO previous, TeamPO replacement) {
        return replacement.toBuilder()
                .createTime(previous.getCreateTime())
                .updateTime(Instant.now())
                .build();
    }

    @Override
    public Collection<Team> findList(Collection<Long> ids) {
        return super.findList(ids);
    }

    @Override
    public List<Team> findAll() {
        return queryByPage(1, Integer.MAX_VALUE).getRecords();
    }

    @Override
    protected Team toModel(TeamPO po) {
        return Team.builder()
                .id(po.getId())
                .name(po.getName())
                .commanderAgentId(po.getCommanderAgentId())
                .members(toMembers(po.getTeamAgents()))
                .description(po.getDescription())
                .rules(po.getRules())
                .avatar(po.getAvatar())
                .createAt(po.getCreateTime())
                .updateAt(po.getUpdateTime())
                .build();
    }

    @Override
    protected TeamPO toPO(Team model) {
        return TeamPO.builder()
                .id(model.getId())
                .name(model.getName())
                .commanderAgentId(model.getCommanderAgentId())
                .teamAgents(toTeamAgents(model.getMembers()))
                .description(model.getDescription())
                .rules(model.getRules())
                .avatar(model.getAvatar())
                .createTime(model.getCreateAt())
                .updateTime(model.getUpdateAt())
                .build();
    }

    private List<TeamMember> toMembers(List<TeamPO.TeamAgentPO> teamAgents) {
        if (teamAgents == null) return List.of();
        return teamAgents.stream()
                .filter(Objects::nonNull)
                .filter(agent -> agent.getAgentId() != null)
                .map(agent -> new TeamMember(agent.getAgentId(), agent.getResponsibility()))
                .toList();
    }

    private List<TeamPO.TeamAgentPO> toTeamAgents(List<TeamMember> members) {
        if (members == null) return List.of();
        return members.stream()
                .filter(Objects::nonNull)
                .map(member -> TeamPO.TeamAgentPO.builder()
                        .agentId(member.agentId())
                        .responsibility(member.responsibility())
                        .build())
                .toList();
    }
}
