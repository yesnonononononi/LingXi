package com.summit.dp.workflow.infrastructure.tools.terminal.backend;

import com.summit.dp.execution.application.service.ExecutionLocator;
import com.summit.dp.task.domain.model.Task;
import com.summit.dp.workflow.infrastructure.stream.AgentEventPublisher;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** 事件只通知界面回查，推送失败不能改变命令执行结果。 */
@Component
@RequiredArgsConstructor
@Slf4j
public class BackgroundTaskBroadcaster {
    public static final String EVENT_NAME = "BACKGROUND_TASK_CHANGED";
    /** 输出增量事件：界面按它增量渲染，不再整段读快照。 */
    public static final String OUTPUT_EVENT_NAME = "BACKGROUND_TASK_OUTPUT";
    private final ExecutionLocator locator;
    private final AgentEventPublisher publisher;

    public void publishChanged(Task task) {
        try {
            Long rootId = locator.resolveRootSessionIdOrNull(task.getSessionId());
            if (rootId == null || rootId <= 0) return;
            publisher.publishBusiness(rootId, EVENT_NAME,
                    new TaskChanged(rootId, task.getSessionId(), task.getId(), task.getStatus().name()));
        } catch (RuntimeException failure) {
            log.warn("推送后台任务变化失败: taskId={}, reason={}", task.getId(), failure.toString());
        }
    }

    /**
     * 推送后台任务的一段输出增量。
     *
     * <p>尽力而为：没有订阅者时静默丢弃（界面没挂载或已切走，挂载后会读快照补齐），推送失败也只记
     * debug —— 界面推不出去绝不能改变命令的执行结果。</p>
     *
     * <p>调用方必须已经完成合并与预算控制（见 {@code BackgroundTaskOutputSink}），这里只管投递。</p>
     *
     * @param task   仍在运行的后台任务，用于解析路由用的根会话
     * @param offset 本段首字符在整条输出中的下标，界面据此与快照拼接
     * @param chunk  已合并的输出增量，非空
     */
    public void publishOutput(Task task, long offset, String chunk) {
        if (chunk.isEmpty()) return;
        try {
            Long rootId = locator.resolveRootSessionIdOrNull(task.getSessionId());
            if (rootId == null || rootId <= 0) return;
            publisher.publishBusiness(rootId, OUTPUT_EVENT_NAME,
                    new TaskOutput(rootId, task.getSessionId(), task.getId(), offset, chunk));
        } catch (RuntimeException failure) {
            log.debug("推送后台任务输出失败: taskId={}, reason={}", task.getId(), failure.toString());
        }
    }

    public record TaskChanged(long rootSessionId, long sessionId, long taskId, String status) { }

    /**
     * 一段输出增量。
     *
     * @param rootSessionId 路由用的根会话
     * @param sessionId     任务所属会话
     * @param taskId        任务标识
     * @param offset        {@code chunk} 首字符在整条输出中的下标
     * @param chunk         输出增量，可能为空串以外的任意片段，不含行边界保证
     */
    public record TaskOutput(long rootSessionId, long sessionId, long taskId, long offset, String chunk) { }
}
