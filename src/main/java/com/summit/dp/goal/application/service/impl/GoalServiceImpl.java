package com.summit.dp.goal.application.service.impl;

import cn.hutool.core.util.IdUtil;
import com.summit.dp.goal.application.GoalCommand;
import com.summit.dp.goal.application.GoalService;
import com.summit.dp.goal.application.GoalVO;
import com.summit.dp.goal.application.GoalVerdict;
import com.summit.dp.goal.application.GoalVerdictCommand;
import com.summit.dp.goal.domain.model.GoalAcceptKind;
import com.summit.dp.goal.domain.model.GoalRoundResult;
import com.summit.dp.goal.domain.model.SessionGoal;
import com.summit.dp.goal.domain.repository.SessionGoalRepository;
import com.summit.dp.shared.exception.ClientException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Optional;

/** 目标状态机：轮次与停滞规则在领域模型里，这里只负责事务与读写。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class GoalServiceImpl implements GoalService {

    private final SessionGoalRepository repository;

    @Override
    @Transactional
    public GoalVO setGoal(GoalCommand command) {
        throwIf(command == null, "目标参数不能为空");
        long sessionId = requireSessionId(command.getSessionId());
        Optional<SessionGoal> existing = repository.findBySessionId(sessionId);
        GoalAcceptKind kind = resolveKind(command.getAcceptCommand());
        // 重设即覆盖同一行：新目标必须从零轮次开始，不能继承上一份目标的预算与失败痕迹。
        Long goalId = existing.map(SessionGoal::getId).orElseGet(IdUtil::getSnowflakeNextId);
        SessionGoal goal = SessionGoal.create(goalId, sessionId, command.getGoalText(), kind,
                command.getAcceptCommand(), Instant.now());
        if (existing.isPresent()) {
            repository.updateById(goal);
        } else {
            repository.save(goal);
        }
        log.info("设定目标: sessionId={}, goalId={}, acceptKind={}", sessionId, goalId, kind);
        return GoalVO.from(goal);
    }

    @Override
    public Optional<GoalVO> findActive(long sessionId) {
        return repository.findBySessionId(sessionId).filter(SessionGoal::isActive).map(GoalVO::from);
    }

    @Override
    public Optional<GoalVO> findCurrent(long sessionId) {
        return repository.findBySessionId(sessionId).map(GoalVO::from);
    }

    @Override
    @Transactional
    public void abandon(long sessionId) {
        repository.findBySessionId(sessionId).ifPresent(goal -> {
            if (!goal.isActive()) {
                return;
            }
            goal.abandon();
            repository.updateById(goal);
            log.info("撤销目标: sessionId={}, goalId={}", sessionId, goal.getId());
        });
    }

    @Override
    @Transactional
    public GoalVerdict verify(GoalVerdictCommand command) {
        throwIf(command == null, "判定参数不能为空");
        Optional<SessionGoal> found = repository.findBySessionId(command.sessionId());
        if (found.isEmpty() || !found.get().isActive()) {
            return GoalVerdict.noActiveGoal();
        }
        SessionGoal goal = found.get();
        if (command.passed()) {
            GoalRoundResult result = goal.recordAchieved();
            repository.updateById(goal);
            log.info("目标达成: sessionId={}, goalId={}, rounds={}",
                    goal.getSessionId(), goal.getId(), goal.getGoalRounds());
            return GoalVerdict.from(result, GoalVO.from(goal), null);
        }
        GoalRoundResult result = goal.recordFailure(command.gap());
        repository.updateById(goal);
        log.info("目标未达成: sessionId={}, goalId={}, rounds={}, stall={}, result={}",
                goal.getSessionId(), goal.getId(), goal.getGoalRounds(), goal.getStallCount(), result);
        return GoalVerdict.from(result, GoalVO.from(goal), command.gap());
    }

    /** 有验收命令即命令型，没有就按人工验收处理。 */
    private GoalAcceptKind resolveKind(String acceptCommand) {
        return acceptCommand == null || acceptCommand.isBlank()
                ? GoalAcceptKind.MANUAL : GoalAcceptKind.COMMAND;
    }

    private long requireSessionId(Long sessionId) {
        throwIf(sessionId == null || sessionId <= 0, "目标必须归属一个会话");
        return sessionId;
    }

    private void throwIf(boolean condition, String err) {
        if (condition) throw new ClientException(err);
    }
}
