package com.summit.lx.workflow.application.input;

import com.summit.core.runtime.loop.ExecutionRepository;
import com.summit.lx.execution.ExecutionAttributes;
import com.summit.lx.execution.ExecutionStatusCodes;
import com.summit.lx.shared.exception.ClientException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 投递后的唯一唤醒判定：「一封邮件投递之后该唤醒谁」只在这里回答。
 *
 * <p>两条路：① 收件会话是根会话（主理人）时唤醒协作根执行（队员互发与主理人补充信息都不触发）；
 * ② 收件是子会话时唤醒它挂起的执行 —— 主理人的回信正是靠这条把等待中的成员重新拉起来。</p>
 *
 * <p>收件人身份按<b>会话</b>认（邮箱按会话归属）：主理人 = 根会话，队友 = 它自己的子会话。
 * 同根同 Agent 多路并行时，回信只落在被指定的那一路邮箱，不会把另一路也拉起来。</p>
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
    /** 成员侧唤醒要取「该子会话的未终结执行」，用的是业务执行仓储，与框架检查点仓储不是同一个。 */
    private final com.summit.lx.execution.domain.repository.ExecutionRepository unfinishedExecutions;

    /**
     * 只读解析协作根执行所在会话：主理人的路由身份就是根会话。
     *
     * @param rootExecutionId 协作根执行 id
     * @return 根执行所在会话 id；根执行查不到或未带会话标识时返回 {@code null}，不抛异常
     */
    public Long rootSessionId(Long rootExecutionId) {
        var root = executionRepository.getObject().findById(String.valueOf(rootExecutionId));
        if (root.isPresent()) {
            return ExecutionAttributes.mailboxOwnerSessionId(
                    root.get().getAgentRequest().runtimeParametersOrDefault().getAttributes());
        }
        // 外部 ACP 指挥者不落框架检查点文件，回查业务 execution 表的 sessionId。
        return rootExecutionId == null ? null
                : unfinishedExecutions.findById(rootExecutionId)
                        .map(com.summit.lx.execution.domain.model.Execution::getSessionId)
                        .orElse(null);
    }

    /**
     * 只读解析协作根执行绑定的主理人<b>角色</b>（Agent id；裸根为 {@code 0}）。
     *
     * <p>只用于「按 agentId 发信时这是不是发给主理人」这类角色判定，不参与邮箱路由
     * （路由认 {@link #rootSessionId}）。
     *
     * @param rootExecutionId 协作根执行 id
     * @return 主理人角色 id；根执行查不到或未绑定主理人时返回 {@code null}，不抛异常
     */
    public Long commanderRoleId(Long rootExecutionId) {
        var root = executionRepository.getObject().findById(String.valueOf(rootExecutionId));
        if (root.isEmpty()) {
            return null;
        }
        return ExecutionAttributes.mailboxRoleId(
                root.get().getAgentRequest().runtimeParametersOrDefault().getAttributes());
    }

    /**
     * 按原根执行确认主理人身份，队员间投递不触发主理人复查。
     *
     * <p>身份解析不到时仍抛错：这一路由调用方裁定「只警告」，不在这里吞咽。</p>
     *
     * @param rootExecutionId    协作根执行 id
     * @param recipientSessionId 收件会话 id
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
     *
     * <p>定位链：收件会话 → 该子会话的未终结执行 → 只挑 {@code SUSPENDED}。运行中的执行正在写自己的
     * 检查点，唤醒会造成控制槽位重登冲突；终态执行已经收口，都不在唤醒面内。</p>
     *
     * <p>不做 sender 过滤：投递给成员的任何新邮件都唤醒它挂起的执行，多走一轮、没等到等待对象的
     * 回信就再次挂起，语义自洽；省掉一次检查点读。</p>
     *
     * @param waiterSessionId 收件子会话 id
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
