package com.summit.dp.workflow.infrastructure.agentflow;

import com.summit.dp.agentflow.application.service.WorkflowRunService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * 工作流启动清扫：把进程崩溃时遗留的未终态运行收口为 INTERRUPTED。
 *
 * <p><b>为什么只有启动这一下能做</b>：推进运行的是本进程里的虚拟线程，进程没了驱动线程也就没了；
 * 库里的 PREPARED / RUNNING / SUSPENDED 行再没人会推，页面上就是一条永远转圈的实例。
 * 挂起也一并收口：审批通过后的续跑要靠本进程的等待者接住，重启后这个等待者已经不存在。</p>
 *
 * <p>清扫失败只记日志，不影响应用启动 —— 一条转圈的记录不能拦住整个客户端。</p>
 */
@Slf4j
@Component
@Order(240)
@RequiredArgsConstructor
public class AgentFlowStartupReaper implements ApplicationListener<ApplicationReadyEvent> {

    private final WorkflowRunService runs;

    @Override
    public void onApplicationEvent(@NonNull ApplicationReadyEvent event) {
        try {
            int interrupted = runs.interruptUnfinished();
            if (interrupted > 0) {
                log.info("workflow_runtime 遗留未终态运行已收口为 INTERRUPTED，共 {} 条", interrupted);
            }
        } catch (RuntimeException failure) {
            log.error("启动清扫遗留工作流运行失败", failure);
        }
    }
}
