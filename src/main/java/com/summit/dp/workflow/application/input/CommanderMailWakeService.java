package com.summit.dp.workflow.application.input;

import com.summit.core.agent.Execution;
import com.summit.core.runtime.loop.ExecutionRepository;
import com.summit.dp.execution.ExecutionAttributes;
import com.summit.dp.execution.ExecutionStatusCodes;
import com.summit.dp.session.domain.model.Session;
import com.summit.dp.session.domain.repo.SessionRepository;
import com.summit.dp.shared.exception.ClientException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 投递后的唯一唤醒判定：「一封邮件投递之后该唤醒谁」只在这里回答。
 *
 * <p>两条路：① 收件人是主理人时唤醒协作根执行（队员互发与主理人补充信息都不触发）；
 * ② 收件人是成员时唤醒它挂起的执行 —— 主理人的回信正是靠这条把等待中的成员重新拉起来。</p>
 *
 * <p>唤醒失败只记日志：邮件已经投出去了，把「没叫醒」反报成「发信失败」只会让模型怀疑投递失败
 * 而重发同一封（回执文案明确禁止重发）。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CommanderMailWakeService {

    private final ObjectProvider<ExecutionRepository> executionRepository;
    private final InputWakeupService wakeups;
    private final SessionRepository sessions;
    /** 成员侧唤醒要取「该子会话的未终结执行」，用的是业务执行仓储，与框架检查点仓储不是同一个。 */
    private final com.summit.dp.execution.domain.repository.ExecutionRepository unfinishedExecutions;

    /**
     * 只读解析协作根执行绑定的主理人身份。
     *
     * @param rootExecutionId 协作根执行 id
     * @return 主理人 Agent id；根执行查不到或未绑定主理人时返回 {@code null}，不抛异常
     */
    public Long commanderAgentId(Long rootExecutionId) {
        var root = executionRepository.getObject().findById(String.valueOf(rootExecutionId));
        if (root.isEmpty()) {
            return null;
        }
        return ExecutionAttributes.mailboxRecipientId(
                root.get().getAgentRequest().runtimeParametersOrDefault().getAttributes());
    }

    /**
     * 按原根执行确认主理人身份，队员间投递不触发主理人复查。
     *
     * <p>身份解析不到时仍抛错：这一路由调用方裁定「只警告」，不在这里吞咽。</p>
     */
    public void wakeIfRecipient(Long rootExecutionId, Long recipientAgentId) {
        Long commanderAgentId = commanderAgentId(rootExecutionId);
        throwIf(commanderAgentId == null, "协作根执行未绑定主理人，无法确认邮件收件人");
        if (commanderAgentId.equals(recipientAgentId)) {
            wakeups.resumeIfInputPending(rootExecutionId);
        }
    }

    /**
     * 唤醒等待该成员回信的挂起执行。
     *
     * <p>定位链：根会话 × 收件 Agent → 该成员的子会话 → 该子会话的未终结执行 → 只挑
     * {@code SUSPENDED}。运行中的执行正在写自己的检查点，唤醒会造成控制槽位重登冲突；
     * 终态执行已经收口，都不在唤醒面内。</p>
     *
     * <p>不做 sender 过滤：投递给成员的任何新邮件都唤醒它挂起的执行，多走一轮、没等到等待对象的
     * 回信就再次挂起，语义自洽；省掉一次检查点读。</p>
     *
     * @param rootSessionId 邮箱业务键（协作根会话 id）
     * @param waiterAgentId 收件成员 Agent id
     */
    public void wakeWaiter(Long rootSessionId, Long waiterAgentId) {
        try {
            Long subSessionId = sessions.findByRootAndAgent(rootSessionId, waiterAgentId)
                    .map(Session::getId)
                    .orElse(null);
            if (subSessionId == null) {
                return;
            }
            for (com.summit.dp.execution.domain.model.Execution execution
                    : unfinishedExecutions.findUnfinishedBySessions(List.of(subSessionId))) {
                if (!ExecutionStatusCodes.isSuspended(execution.getStatus())) {
                    continue;
                }
                wakeups.resumeIfInputPending(execution.getId());
            }
        } catch (RuntimeException e) {
            log.warn("邮件投递后唤醒等待回信的执行失败: rootSessionId={}, waiterAgentId={}, cause={}",
                    rootSessionId, waiterAgentId, e.toString());
        }
    }

    private void throwIf(boolean condition, String err) {
        if (condition) throw new ClientException(err);
    }
}
