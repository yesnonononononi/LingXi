package com.summit.lx.team.infrastructure.repository;

import com.summit.ddd.infrastructure.repository.json.AbstractJsonRepository;
import com.summit.lx.team.domain.model.Team;
import com.summit.lx.team.domain.repository.TeamRepository;
import com.summit.lx.team.infrastructure.persistence.po.TeamPO;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Repository;

import java.nio.file.Path;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Objects;

/**
 * Team 仓储：JSON 文件存储（{@code teams.json}），库内 {@code team} 表已由 V45 退休。
 *
 * <p>成员名单存逗号分隔 id 串；{@code status} 是历史列，迁移前就没进领域模型，这里继续不映射。</p>
 */
@Repository
public class TeamRepositoryImpl extends AbstractJsonRepository<Team, TeamPO>
        implements TeamRepository {

    private static final String SEPARATOR = ",";

    public TeamRepositoryImpl(
            @Value("${lingxi.config.team.path:${user.home}/.lingxi/config/teams.json}") String path) {
        super(Path.of(path), TeamPO.class);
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
    protected Team toModel(TeamPO po) {
        return Team.builder()
                .id(po.getId())
                .name(po.getName())
                .commanderAgentId(po.getCommanderAgentId())
                .agentIds(parseAgentIds(po.getAgentIds()))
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
                .agentIds(writeAgentIds(model.getAgentIds()))
                .description(model.getDescription())
                .rules(model.getRules())
                .avatar(model.getAvatar())
                .createTime(model.getCreateAt())
                .updateTime(model.getUpdateAt())
                .build();
    }

    private List<Long> parseAgentIds(String raw) {
        if (raw == null || raw.isBlank()) return List.of();
        return Arrays.stream(raw.split(SEPARATOR))
                .map(String::trim)
                .filter(id -> !id.isEmpty())
                .map(Long::valueOf)
                .toList();
    }

    private String writeAgentIds(List<Long> agentIds) {
        if (agentIds == null || agentIds.isEmpty()) return null;
        return agentIds.stream()
                .filter(Objects::nonNull)
                .map(String::valueOf)
                .reduce((a, b) -> a + SEPARATOR + b)
                .orElse(null);
    }
}
