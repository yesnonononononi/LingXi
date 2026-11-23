package com.summit.dp.workflow.infrastructure.lifecycle;

import com.summit.core.runtime.loop.ExecutionControlSignal;
import com.summit.dp.shared.exception.ClientException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 槽位双索引（{@code roots.controls} 与 {@code slots}）的不变式守卫。
 *
 * <h2>为什么需要这一组</h2>
 *
 * <p>两份索引靠手工同步：{@code attach} 同时写、{@code removeSlot} / {@code forgetFinishedExecution}
 * 同时删，而 {@code detachSettledSlot} 只摘根视图、故意保留登记（那是邮件接管的凭据）。
 * 任何一条新增路径漏同步，后果要么是内存泄漏，要么是「根永远收不了尾」。
 * 这些事实单看代码很难长期守住，所以用一组可观测断言钉住它们。</p>
 *
 * <h2>断言只用公开 API</h2>
 *
 * <p>不反射读私有字段：{@code isRegistered} 反映 {@code slots}，{@code hasUnfinishedChildren}
 * 反映根视图，两者的组合就是「两份索引是否一致」的可观测形态。将来把两份索引合并，
 * 这组断言仍然成立。</p>
 */
class SessionExecutionRegistrySlotInvariantTest {

    private static final long ROOT_SESSION_ID = 920L;
    private static final long CHILD_SESSION_ID = 921L;

    @Test
    @DisplayName("根执行登记：运行视图与登记表同时可见")
    void beginRootRegistersBothViews() {
        SessionExecutionRegistry registry = new SessionExecutionRegistry();
        registry.beginRoot(ROOT_SESSION_ID, "root-1");

        assertTrue(registry.isRootRunning(ROOT_SESSION_ID), "受理资格已占，必须判定为运行中");
        assertTrue(registry.isRegistered("root-1"), "根执行的槽位必须同时进入登记表");
        assertFalse(registry.hasUnfinishedChildren(ROOT_SESSION_ID), "根自身的槽位不算子执行");
    }

    @Test
    @DisplayName("子执行登记：根视图与登记表同时可见")
    void pendingChildAppearsInBothViews() {
        SessionExecutionRegistry registry = new SessionExecutionRegistry();
        registry.beginRoot(ROOT_SESSION_ID, "root-1");

        assertTrue(registry.registerPendingChild(ROOT_SESSION_ID, CHILD_SESSION_ID, "child-1", "root-1"));
        assertTrue(registry.hasUnfinishedChildren(ROOT_SESSION_ID), "已受理未开跑也必须计入未结束");
        assertTrue(registry.isRegistered("child-1"), "根视图里的槽位必须能在登记表里找到");
    }

    @Test
    @DisplayName("子执行注销：两个视图一起消失")
    void unregisterChildClearsBothViews() {
        SessionExecutionRegistry registry = new SessionExecutionRegistry();
        registry.beginRoot(ROOT_SESSION_ID, "root-1");
        registry.registerPendingChild(ROOT_SESSION_ID, CHILD_SESSION_ID, "child-1", "root-1");

        boolean becameEmpty = registry.unregisterChild(ROOT_SESSION_ID, CHILD_SESSION_ID, "child-1");

        assertTrue(becameEmpty, "唯一子执行注销后应报告「已无子执行」，根据此判断能否收尾");
        assertFalse(registry.hasUnfinishedChildren(ROOT_SESSION_ID));
        assertFalse(registry.isRegistered("child-1"), "注销后登记表里不能再残留槽位");
    }

    @Test
    @DisplayName("停止后拒绝登记新的子执行")
    void cancelRejectsNewChildRegistration() {
        SessionExecutionRegistry registry = new SessionExecutionRegistry();
        registry.beginRoot(ROOT_SESSION_ID, "root-1");
        registry.cancelRoot(ROOT_SESSION_ID);

        assertFalse(registry.registerPendingChild(ROOT_SESSION_ID, CHILD_SESSION_ID, "child-1", "root-1"),
                "根已停止，新子执行不得进入登记");
        assertFalse(registry.isRegistered("child-1"), "被拒的登记不能留下半截槽位");
        assertFalse(registry.hasUnfinishedChildren(ROOT_SESSION_ID));
    }

    @Test
    @DisplayName("已终结槽位：根视图摘掉、登记保留，清理后两处都消失")
    void settledSlotLeavesRootViewButKeepsRegistration() {
        SessionExecutionRegistry registry = new SessionExecutionRegistry();
        registry.beginRoot(ROOT_SESSION_ID, "root-1");
        registry.registerPendingChild(ROOT_SESSION_ID, CHILD_SESSION_ID, "child-1", "root-1");

        registry.recordExecution(ROOT_SESSION_ID, CHILD_SESSION_ID, "child-1", true);

        assertFalse(registry.hasUnfinishedChildren(ROOT_SESSION_ID),
                "终态槽位必须从根视图摘掉，否则根永远判定「还有子代理在跑」");
        assertTrue(registry.isRegistered("child-1"),
                "登记故意保留：这是「本进程知道这个执行」的凭据，邮件接管要用");

        registry.forgetFinishedExecution("child-1");
        assertFalse(registry.isRegistered("child-1"), "清理后两处都不该再有它");
    }

    @Test
    @DisplayName("根资格释放：未落过检查点的槽位一并回收")
    void finishRootReclaimsUncommittedSlot() {
        SessionExecutionRegistry registry = new SessionExecutionRegistry();
        registry.beginRoot(ROOT_SESSION_ID, "root-1");
        ExecutionControlSignal signal = registry.acquire("root-1");
        assertTrue(registry.release(signal));

        registry.finishRoot(ROOT_SESSION_ID, "root-1");

        assertFalse(registry.isRootRunning(ROOT_SESSION_ID), "资格释放后不再算运行中");
        assertFalse(registry.isRegistered("root-1"),
                "从未落地检查点的槽位在释放资格时一并回收 —— 因此挂起态拦截只能靠库判定");
    }

    @Test
    @DisplayName("beginRoot 对未终结的根槽位拒绝开第二轮")
    void beginRootRejectsWhenOpenRootSlotRemains() {
        SessionExecutionRegistry registry = new SessionExecutionRegistry();
        registry.beginRoot(ROOT_SESSION_ID, "root-1");
        // 让根槽位处于「已落库、未终结、无运行占用」，正是挂起恢复窗口的形状。
        registry.restoreExecution(ROOT_SESSION_ID, ROOT_SESSION_ID, "root-1");
        ExecutionControlSignal signal = registry.acquire("root-1");
        assertTrue(registry.release(signal));
        registry.finishRoot(ROOT_SESSION_ID, "root-1");

        assertFalse(registry.isRootRunning(ROOT_SESSION_ID), "挂起后不再算「正在运行」");
        assertThrows(ClientException.class,
                () -> registry.beginRoot(ROOT_SESSION_ID, "root-2"),
                "未终结的根槽位仍占坑：判据比 isRootRunning 严格一档，不能合并");
    }
}
