package com.summit.dp.workflow.application.pending;

import com.summit.dp.workflow.application.chat.PreparedChatExecutor;
import com.summit.dp.workflow.application.chat.RuntimeContext;
import com.summit.dp.workflow.domain.pending.repo.PendingTaskRepository;
import com.summit.dp.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 待发送任务的受理事务：**删除任务行与新轮次落库必须在同一个事务里**。
 *
 * <p>拆成两个事务只有两种失败形态，都不允许：行删了轮次没落（用户输入凭空消失）、
 * 轮次落了行还在（同一句话跑两轮）。</p>
 *
 * <p>为什么另起一个类：{@code @Transactional} 靠代理，写在调用方自己的私有方法上会静默失效。
 * 这也是 {@code PreparedChatExecutor.admit} 当初独立成 bean 的同一条理由。</p>
 */
@Service
@RequiredArgsConstructor
public class PendingTaskAdmission {

    private final PreparedChatExecutor chatExecutor;
    private final PendingTaskRepository pendingTasks;
    private final SessionExecutionRegistry sessionExecutionRegistry;
    private final ApplicationEventPublisher events;

    @Transactional(rollbackFor = Exception.class)
    public RuntimeContext admit(RuntimeContext context, long taskId) {
        RuntimeContext committed;
        try {
            committed = chatExecutor.admit(context);
        } catch (RuntimeException | LinkageError failure) {
            // 与普通受理同口径：提交失败必须自己释放运行资格，否则会话被永久锁死在「执行中」。
            sessionExecutionRegistry.finishRoot(context.executionContext().rootSessionId(),
                    context.executionContext().executionId());
            throw failure;
        }
        long rootSessionId = context.executionContext().rootSessionId();
        pendingTasks.findById(taskId).ifPresent(consumed -> {
            pendingTasks.delete(consumed);
            // 消费就是删行，必须通知界面回查：认领只翻内存标记、released 也不发事件，
            // 漏这一条前端就会一直挂着一条库里已经不存在的消息，直到 60s 兜底刷新。
            // 事件在事务内发、由 SSE 桥的 AFTER_COMMIT 出网 —— 回滚时行还在，界面就不该少一条。
            events.publishEvent(new PendingQueueChanged(rootSessionId));
        });
        return committed;
    }
}
