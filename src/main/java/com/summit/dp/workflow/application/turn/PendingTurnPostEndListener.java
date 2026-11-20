package com.summit.dp.workflow.application.turn;

import com.summit.dp.workflow.application.pending.PendingTaskDispatcher;
import com.summit.dp.workflow.application.pending.PendingTaskService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * 待发送队列的轮次后置处理：正常结束就接力，失败就先把队头停下来。
 *
 * <p><b>order 最小</b>：用户的显式输入优先于邮件 / 后台任务这类自动续跑，
 * 后面的监听器看到「还有待发送任务」会自己让位（{@code PendingTaskService#deferAutomatic}）。</p>
 *
 * <p><b>失败为什么是暂停而不是照常派发</b>：用户还没看到失败原因，排在下一条的输入
 * 不该自己发出去。暂停后由他决定「继续」还是「撤销」，与停止、崩溃遗留使用同一个状态与按钮。</p>
 *
 * <p>用 {@link ObjectProvider} 取派发器是为了断开启动期循环依赖：
 * 派发要提交新执行，执行器又要发布本事件。{@code PendingTaskService} 没有这层关系，直接注入。</p>
 */
@Component
@RequiredArgsConstructor
public class PendingTurnPostEndListener implements TurnPostEndListener {

    public static final int ORDER = -900;

    private final ObjectProvider<PendingTaskDispatcher> dispatchers;
    private final PendingTaskService pendingTasks;

    @Override
    public int order() {
        return ORDER;
    }

    @Override
    public void onTurnEnded(TurnPostEndContext context) {
        // 队列属根会话：子执行结束不是「根的这一轮结束」，不能替根会话做任何队列决定。
        if (context.sessionId() != context.rootSessionId()) {
            return;
        }
        if (context.failed()) {
            pendingTasks.pauseForFailedTurn(context.rootSessionId());
            return;
        }
        // 被停止、被挂起时上一轮并没有成为「可以往下走」的事实；停止那条由停止入口自己暂停队列。
        if (!context.completed()) {
            return;
        }
        PendingTaskDispatcher dispatcher = dispatchers.getIfAvailable();
        if (dispatcher == null) {
            return;
        }
        dispatcher.relay(context.rootSessionId());
    }
}
