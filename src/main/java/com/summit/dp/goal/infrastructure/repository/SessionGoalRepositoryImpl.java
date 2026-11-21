package com.summit.dp.goal.infrastructure.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.summit.ddd.infrastructure.repository.AbstractRepository;
import com.summit.dp.goal.domain.model.GoalAcceptKind;
import com.summit.dp.goal.domain.model.GoalStatus;
import com.summit.dp.goal.domain.model.SessionGoal;
import com.summit.dp.goal.domain.repository.SessionGoalRepository;
import com.summit.dp.goal.infrastructure.persistence.mapper.SessionGoalMapper;
import com.summit.dp.goal.infrastructure.persistence.po.SessionGoalPO;
import org.jspecify.annotations.NonNull;
import org.springframework.stereotype.Repository;

import java.util.Optional;

/** 目标仓储实现：单行聚合，读写都不需要锁。 */
@Repository
public class SessionGoalRepositoryImpl extends AbstractRepository<SessionGoal, SessionGoalPO, Long>
        implements SessionGoalRepository {

    private final SessionGoalMapper mapper;

    public SessionGoalRepositoryImpl(SessionGoalMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    protected @NonNull BaseMapper<SessionGoalPO> mapper() {
        return mapper;
    }

    @Override
    public Optional<SessionGoal> findBySessionId(long sessionId) {
        return findBy(new LambdaQueryWrapper<SessionGoalPO>().eq(SessionGoalPO::getSessionId, sessionId));
    }

    @Override
    protected SessionGoal toModel(SessionGoalPO po) {
        return SessionGoal.restore(
                po.getId(), po.getSessionId(), po.getGoalText(),
                GoalAcceptKind.valueOf(po.getAcceptKind()), po.getAcceptCommand(),
                GoalStatus.valueOf(po.getStatus()),
                po.getGoalRounds() == null ? 0 : po.getGoalRounds(),
                po.getStallCount() == null ? 0 : po.getStallCount(),
                po.getLastGap(), po.getLastGapFingerprint(),
                po.getCreateAt(), po.getUpdateAt());
    }

    @Override
    protected SessionGoalPO toPO(SessionGoal model) {
        SessionGoalPO po = new SessionGoalPO();
        po.setId(model.getId());
        po.setSessionId(model.getSessionId());
        po.setGoalText(model.getGoalText());
        po.setAcceptKind(model.getAcceptKind().name());
        po.setAcceptCommand(model.getAcceptCommand());
        po.setStatus(model.getStatus().name());
        po.setGoalRounds(model.getGoalRounds());
        po.setStallCount(model.getStallCount());
        po.setLastGap(model.getLastGap());
        po.setLastGapFingerprint(model.getLastGapFingerprint());
        po.setCreateAt(model.getCreateAt());
        po.setUpdateAt(model.getUpdateAt());
        return po;
    }
}
