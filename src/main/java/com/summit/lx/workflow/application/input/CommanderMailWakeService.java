package com.summit.lx.workflow.application.input;

import com.summit.core.runtime.loop.ExecutionRepository;
import com.summit.lx.execution.ExecutionAttributes;
import com.summit.lx.execution.ExecutionStatusCodes;
import com.summit.lx.session.domain.model.Session;
import com.summit.lx.session.domain.repo.SessionRepository;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.team.application.service.TeamService;
import com.summit.lx.team.application.vo.TeamVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 投递后的唯一唤醒与根执行归属判定：「根执行属于哪条会话/哪个主理人/哪个团队」与
 * 「一封邮件投递之后该唤醒谁」全部收敛在此处。
 *
 * <p>本地执行优先从框架检查点读取；外部 ACP 指挥者不落框架检查点文件，统一按业务 {@code execution}
 * 表的 {@code findSessionId} → {@code session} → {@code team} 解析，消除各调用点各自兜底造成的断链。</p>
 */
@Slf4j
@Component
public class CommanderMailWakeService {

    /** 协作根执行的归属快照：会话、主理人角色 ID（裸根为 0）、团队 ID（非团队会话可空）。 */
    public record RootIdentity(long sessionId, Long commanderRoleId, Long teamId) {
    }

    private final ObjectProvider<ExecutionRepository> executionRepository;
    private final InputWakeupService wakeups;
    /** 成员侧唤醒与外部根反查使用业务执行仓储，与框架检查点仓储不是同一个。 */
    private final com.summit.lx.execution.domain.repository.ExecutionRepository unfinishedExecutions;
    private final SessionRepository sessionRepository;
    private final TeamService teamService;

    @Autowired
    public CommanderMailWakeService(ObjectProvider<ExecutionRepository> executionRepository,
                                    InputWakeupService wakeups,
                                    com.summit.lx.execution.domain.repository.ExecutionRepository unfinishedExecutions,
                                    SessionRepository sessionRepository,
                                    TeamService teamService) {
        this.executionRepository = executionRepository;
        this.wakeups = wakeups;
        this.unfinishedExecutions = unfinishedExecutions;
        this.sessionRepository = sessionRepository;
        this.teamService = teamService;
    }

    /** 轻量单测构造重载（仅本地检查点场景）。 */
    public CommanderMailWakeService(ObjectProvider<ExecutionRepository> executionRepository,
                                    InputWakeupService wakeups,
                                    com.summit.lx.execution.domain.repository.ExecutionRepository unfinishedExecutions) {
        this(executionRepository, wakeups, unfinishedExecutions, null, null);
    }

    /**
     * 根执行归属解析的单一入口：依次查本地框架检查点 → 业务 {@code execution.session_id} + {@code session} + {@code team}。
     *
     * @param rootExecutionId 协作根执行 ID
     * @return 根执行归属快照；无法定位时返回空
     */
    public Optional<RootIdentity> resolveRoot(Long rootExecutionId) {
        if (rootExecutionId == null) {
            return Optional.empty();
        }
        var root = executionRepository.getObject().findById(String.valueOf(rootExecutionId));
        if (root.isPresent()) {
            Map<String, Object> attrs = root.get().getAgentRequest().runtimeParametersOrDefault().getAttributes();
            Long sessionId = ExecutionAttributes.mailboxOwnerSessionId(attrs);
            if (sessionId == null) {
                return Optional.empty();
            }
            Long roleId = ExecutionAttributes.mailboxRoleId(attrs);
            Long teamId = ExecutionAttributes.readLong(attrs, ExecutionAttributes.TEAM_ID);
            return Optional.of(new RootIdentity(sessionId, roleId, teamId));
        }
        // 外部 ACP 指挥者不落框架检查点文件，按只读单列 findSessionId 回查会话与团队指挥者。
        Long sessionId = unfinishedExecutions.findSessionId(rootExecutionId).orElse(null);
        if (sessionId == null) {
            return Optional.empty();
        }
        Session session = sessionRepository == null ? null : sessionRepository.findById(sessionId).orElse(null);
        Long teamId = session == null ? null : session.getTeamId();
        Long roleId = resolveCommanderRole(session, teamId);
        return Optional.of(new RootIdentity(sessionId, roleId, teamId));
    }

    private Long resolveCommanderRole(Session session, Long teamId) {
        if (teamId != null && teamService != null) {
            TeamVO team = teamService.findById(teamId).getData();
            if (team != null && team.getCommanderAgentId() != null) {
                return team.getCommanderAgentId();
            }
        }
        if (session != null && session.getExecutorAgentId() != null) {
            return session.getExecutorAgentId();
        }
        return 0L;
    }

    /** 只读解析协作根执行所在会话：主理人的路由身份就是根会话。 */
    public Long rootSessionId(Long rootExecutionId) {
        return resolveRoot(rootExecutionId).map(RootIdentity::sessionId).orElse(null);
    }

    /** 只读解析协作根执行绑定的主理人角色（Agent id；裸根为 {@code 0}）。 */
    public Long commanderRoleId(Long rootExecutionId) {
        return resolveRoot(rootExecutionId).map(RootIdentity::commanderRoleId).orElse(null);
    }

    /**
     * 按原根执行确认主理人身份，队员间投递不触发主理人复查。
     */
    public void wakeIfRecipient(Long rootExecutionId, Long recipientSessionId) {
        Long commanderSessionId = rootSessionId(rootExecutionId);
        throwIf(commanderSessionId == null, "协作根执行未绑定主理人，无法确认邮件收件人");
        if (commanderSessionId.equals(recipientSessionId)) {
            wakeups.resumeIfInputPending(rootExecutionId);
        }
    }

    /**
     * 唤醒等待该成员回信的挂起执行。
     */
    public void wakeWaiter(Long waiterSessionId) {
        try {
            if (waiterSessionId == null) {
                return;
            }
            for (com.summit.lx.execution.domain.model.Execution execution
                    : unfinishedExecutions.findUnfinishedBySessions(List.of(waiterSessionId))) {
                if (!ExecutionStatusCodes.isSuspended(execution.getStatus())) {
                    continue;
                }
                wakeups.resumeIfInputPending(execution.getId());
            }
        } catch (RuntimeException e) {
            log.warn("邮件投递后唤醒等待回信的执行失败: waiterSessionId={}, cause={}",
                    waiterSessionId, e.toString());
        }
    }

    private void throwIf(boolean condition, String err) {
        if (condition) throw new ClientException(err);
    }
}
