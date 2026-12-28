package com.summit.lx.workflow.infrastructure.listener.execution;

import com.summit.lx.execution.application.service.ExecutionLocator;
import com.summit.lx.execution.application.service.SessionExecutionStateChanged;
import com.summit.lx.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 执行状态提交之后同步会话运行登记。
 *
 * <p><b>为什么挂事件，不让各执行链路自己调</b>：登记表是进程内事实，但它只能由「状态真的写进库」
 * 驱动。本地框架运行时与外部 ACP 执行都从 {@code ExecutionCheckpointService#save} 写状态，
 * 订阅这一处即可覆盖全部执行类别；各链路各自补一次调用的话，新加一类执行就会再漏一次
 * —— 外部 ACP 执行就是这么漏的：登记原先挂在本地仓储的提交回调上，而它从不走那条路，
 * 停止后槽位永远收不掉，会话被永久判为「正在执行中」。</p>
 *
 * <p>必须是提交后回调：写状态的事务回滚时，登记不得先行生效；反过来已提交的终态必须
 * 把终态登记补上，否则槽位不会被释放。</p>
 */
@Component
@RequiredArgsConstructor
public class ExecutionStateRecordListener {

    private final SessionExecutionRegistry executionRegistry;
    private final ExecutionLocator executionLocator;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onExecutionStateChanged(SessionExecutionStateChanged event) {
        if (event.sessionId() == null || event.executionId() == null) {
            return;
        }
        Long rootSessionId = executionRegistry.registeredRootSessionOf(event.executionId());
        if (rootSessionId == null) {
            rootSessionId = executionLocator.resolveRootSessionIdOrNull(event.sessionId());
        }
        if (rootSessionId == null) {
            // 会话已删除：没有根视图可登记，会话级清理负责连槽位一起回收。
            return;
        }
        executionRegistry.recordExecution(rootSessionId, event.sessionId(), event.executionId(), event.terminal());
    }
}
