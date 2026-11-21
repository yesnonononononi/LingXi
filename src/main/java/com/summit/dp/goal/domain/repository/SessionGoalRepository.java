package com.summit.dp.goal.domain.repository;

import com.summit.ddd.domain.repository.RepositoryTemplate;
import com.summit.dp.goal.domain.model.SessionGoal;

import java.util.Optional;

/** 目标仓储：每会话至多一行，读写都以会话为唯一入口。 */
public interface SessionGoalRepository extends RepositoryTemplate<SessionGoal, Long> {

    /** 按会话读取目标本体，状态由调用方判断。 */
    Optional<SessionGoal> findBySessionId(long sessionId);
}
