package com.summit.dp.workflow.application.scheduled;

import cn.hutool.core.util.IdUtil;
import com.summit.dp.session.application.service.SessionService;
import com.summit.dp.session.domain.model.SessionExecutionBinding;
import com.summit.dp.shared.vo.SessionVO;
import com.summit.dp.workflow.application.chat.PreparedChatExecutor;
import com.summit.dp.workflow.application.chat.RuntimeContext;
import com.summit.dp.workflow.domain.scheduled.model.ScheduledTask;
import com.summit.dp.workflow.domain.scheduled.repo.ScheduledTaskRepository;
import com.summit.dp.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Instant;

/**
 * 一次定时任务运行的编排：抢占 → 建审计会话 → 回填 → 通知 → 组装请求 → 提交执行，任一步失败即幂等结算。
 *
 * <p>从派发器抽出的目的：派发器只该负责「扫表 + 并发去重 + 交给执行」，
 * 而「跑一轮要按什么顺序做哪几件事」放在这里，改运行流程时不必碰扫描逻辑。</p>
 *
 * <p>依赖数量偏多是这段编排的固有形状（仓储/会话/结算/追踪/请求装配/执行提交/执行登记各司其职），
 * 继续拆只会得到纯转发层，故不拆。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ScheduledTaskRunLauncher {

    private final ScheduledTaskRepository repository;
    private final ScheduledTaskSettlementService settlementService;
    private final ScheduledTaskExecutionTracker tracker;
    private final ScheduledTaskRunPreparer runPreparer;
    private final SessionService sessionService;
    private final PreparedChatExecutor chatExecutor;
    private final SessionExecutionRegistry sessionExecutionRegistry;

    /**
     * 尝试跑一轮。
     *
     * @return {@code false} 表示没抢到执行权（任务已被暂停、编辑或已由别的线程领走），调用方无需处理
     */
    public boolean launch(ScheduledTask task) {
        Instant now = Instant.now();
        long executionId = IdUtil.getSnowflakeNextId();
        String executionIdText = Long.toString(executionId);

        // 先占库再建会话：抢不到时还没有任何副作用（会话未建、执行未登记），直接返回。
        if (!repository.claimForRun(task.getId(), executionId, now)) {
            return false;
        }
        tracker.register(executionIdText, task.getId());

        long sessionId = 0L;
        boolean rootRegistered = false;
        try {
            // 任务的 Agent 固化为本条审计会话的执行身份：与其它会话各自独立。
            // 任务自己的审批档位不落到会话上（审批是全局设置）—— 无人值守那次计算走
            // ScheduledTaskRunPreparer 的 overrides.permissionMode。
            SessionExecutionBinding binding = new SessionExecutionBinding(null, task.getAgentId());
            SessionVO session = sessionService
                    .createScheduledSession(task.getId(), buildSessionTitle(task), task.getWorkspaceId(), binding)
                    .getData();
            if (session == null || session.getId() == null) {
                throw new IllegalStateException("创建定时任务会话失败");
            }
            sessionId = session.getId();
            repository.bindClaimedSession(task.getId(), executionId, sessionId);
            settlementService.notifyStarted(task, executionId, sessionId, now);

            ScheduledTaskRunPreparer.PreparedRun prepared = runPreparer.prepare(task, sessionId, executionIdText);
            sessionExecutionRegistry.beginRoot(sessionId, executionIdText);
            rootRegistered = true;

            RuntimeContext committed = chatExecutor.admit(prepared.context(), prepared.commandId());
            chatExecutor.submitAsync(committed);
            return true;
        } catch (RuntimeException | LinkageError failure) {
            if (rootRegistered) {
                sessionExecutionRegistry.finishRoot(sessionId, executionIdText);
            }
            settlementService.settleFailure(task.getId(), executionId, failure.getMessage(), Instant.now());
            log.warn("定时任务受理或提交执行失败: taskId={}, sessionId={}, executionId={}",
                    task.getId(), sessionId, executionId, failure);
            return true;
        }
    }

    /** 审计会话标题：取任务名（缺省取指令前段），加「[定时] 」前缀便于在审计列表里一眼认出。 */
    private static String buildSessionTitle(ScheduledTask task) {
        String base = (task.getTitle() != null && !task.getTitle().isBlank())
                ? task.getTitle().strip()
                : task.getInputText().strip();
        String prefix = "[定时] ";
        int maxBase = 25 - prefix.length();
        return prefix + (base.length() <= maxBase ? base : base.substring(0, maxBase));
    }
}
