package com.summit.dp.workflow.infrastructure.lifecycle;

import com.summit.dp.execution.ExecutionStatusCodes;
import com.summit.dp.execution.domain.model.Execution;
import com.summit.dp.execution.domain.repository.ExecutionRepository;
import com.summit.dp.session.application.port.SessionExecutionGuard;
import com.summit.dp.shared.exception.ClientException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.List;
import java.util.function.Predicate;

/**
 * 会话执行闸门：一次 {@code IN} 查询判断整棵树还有没有没走完的执行。
 *
 * <p>两道判据共用同一次查询，只换「哪个状态算未结束」：删除会话放过挂起（没有线程在写，
 * 删掉正等于放弃挂起），换绑团队连挂起一起拦（那一轮的编排身份已固化在快照里，
 * 恢复不重建提示词）。判据细节见 {@link SessionExecutionGuard}。</p>
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class RunningExecutionGuard implements SessionExecutionGuard {

    private final ExecutionRepository executions;

    @Override
    public void requireNoRunningExecution(Collection<Long> sessionIds, String rejectionMessage) {
        requireNoneMatching(sessionIds, ExecutionStatusCodes::isRunning, rejectionMessage);
    }

    @Override
    public void requireNoUnfinishedExecution(Collection<Long> sessionIds, String rejectionMessage) {
        // 挂起也算未结束：状态为 null 时按未终结处理，宁可拒绝也不放过一次已固化的编排。
        requireNoneMatching(sessionIds, status -> !ExecutionStatusCodes.isTerminal(status), rejectionMessage);
    }

    @Override
    public void requireNoAnyRunningExecution() {
        List<Long> unfinishedSessions = executions.findUnfinishedSessionIds();
        if (!unfinishedSessions.isEmpty()) {
            requireNoRunningExecution(unfinishedSessions);
        }
    }

    /** 命中 {@code blocks} 的执行即拒绝；文案由调用方决定，判据只有这一处。 */
    private void requireNoneMatching(Collection<Long> sessionIds, Predicate<Integer> blocks,
                                     String rejectionMessage) {
        if (sessionIds == null || sessionIds.isEmpty()) {
            return;
        }
        List<Long> blocking = executions.findUnfinishedBySessions(sessionIds).stream()
                .filter(execution -> blocks.test(execution.getStatus()))
                .map(Execution::getId)
                .toList();
        if (blocking.isEmpty()) {
            return;
        }
        log.info("拒绝会话操作: 仍有执行未结束, sessionCount={}, executions={}", sessionIds.size(), blocking);
        throw new ClientException(rejectionMessage);
    }
}
