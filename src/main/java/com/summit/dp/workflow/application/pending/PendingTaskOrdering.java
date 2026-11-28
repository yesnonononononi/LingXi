package com.summit.dp.workflow.application.pending;

import com.summit.dp.workflow.domain.pending.repo.PendingTaskRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 队列重排的事务边界：把 {@code sort_order} 整批重编号。
 *
 * <p>为什么另起一个类：{@code @Transactional} 靠代理生效，写在 {@link PendingTaskService}
 * 自己的方法上会静默失效（与 {@code PendingTaskAdmission} 同一原因）。</p>
 *
 * <p>为什么必须是一个事务：派发扫描跑在另一个线程（轮次结束事件 + 500ms 兜底），
 * 改到一半的顺序会让它把用户正往下挪的那条当成队头发出去 —— 顺序错位是静默的，
 * 用户只会看到「消息发错顺序了」。</p>
 */
@Component
@RequiredArgsConstructor
public class PendingTaskOrdering {

    private final PendingTaskRepository pendingTasks;

    /** 按给定顺序重编号为 {@code 0..n-1}；合法性由应用层先校验完。 */
    @Transactional(rollbackFor = Exception.class)
    public void apply(long sessionId, List<Long> orderedIds) {
        pendingTasks.renumber(sessionId, orderedIds);
    }
}
