package com.summit.dp.workflow.infrastructure.lifecycle.startup;

import com.summit.dp.workflow.application.scheduled.ScheduledTaskDispatcher;
import com.summit.dp.workflow.application.scheduled.ScheduledTaskSettlementService;
import com.summit.dp.workflow.domain.scheduled.model.ScheduledTask;
import com.summit.dp.workflow.domain.scheduled.repo.ScheduledTaskRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;

/**
 * 定时任务启动收尸与调度激活钩子（在 {@code ExecutionStartupReaper} 与 {@code ChatTurnStartupReaper} 之后执行）：
 *
 * <p>把应用崩溃时遗留在 {@code RUNNING} 状态的定时任务本轮收口为 FAILED，重算下次执行时间并恢复为
 * {@code ACTIVE}，随后开启后台扫描器 —— 绝不因单次崩溃或单条收口异常阻断整个定时调度系统。</p>
 */
@Slf4j
@Component
@Order(250)
@RequiredArgsConstructor
public class ScheduledTaskStartupReaper implements ApplicationListener<ApplicationReadyEvent> {

    private final ScheduledTaskRepository repository;
    private final ScheduledTaskSettlementService settlementService;
    private final ScheduledTaskDispatcher dispatcher;

    @Override
    public void onApplicationEvent(@NonNull ApplicationReadyEvent event) {
        try {
            List<ScheduledTask> running = repository.findInFlight();
            Instant now = Instant.now();
            int recovered = 0;
            for (ScheduledTask task : running) {
                try {
                    settlementService.recoverCrash(task.getId(), now);
                    recovered++;
                } catch (RuntimeException failure) {
                    log.error("定时任务启动收口失败，跳过本条继续恢复调度: taskId={}", task.getId(), failure);
                }
            }
            if (recovered > 0) {
                log.info("scheduled_task 遗留 RUNNING 已收口并恢复调度，共 {} 条", recovered);
            }
        } catch (RuntimeException failure) {
            log.error("扫描遗留 RUNNING 定时任务失败，仍继续启动调度器", failure);
        } finally {
            dispatcher.startScheduler();
        }
    }
}
