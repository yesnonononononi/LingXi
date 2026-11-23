package com.summit.dp.workflow.infrastructure.lifecycle;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 停止意图（受理序号 + 停止水位）的守卫。
 *
 * <h2>为什么需要这一组</h2>
 *
 * <p>P0-1 把解析挪出 {@code control} 闸门后，「用户点停止」与「受理还没落库」之间的窗口从一次
 * 解析变成一个解析 + 一次提交。窗口里点停止，{@code cancelRoot} 只能把 {@code cancelled} 置真，
 * 而随后的 {@code beginRoot} 按「新一轮重新开放受理」把它清零 —— 那次点击不留痕迹。</p>
 *
 * <p>判据因此换成序号：停止只盖住「当时已在受理中的那一轮」，之后的新一轮序号更大、天然放过，
 * 所以水位永远不用清。这几条断言钉住的正是「盖住旧的、放过新的」。</p>
 */
class StopIntentTest {

    private static final long ROOT_SESSION_ID = 930L;

    @Test
    @DisplayName("从未停止：受理不算被停止")
    void freshAdmissionIsNotStopped() {
        SessionExecutionRegistry registry = new SessionExecutionRegistry();
        registry.beginRoot(ROOT_SESSION_ID, "root-1");

        assertFalse(registry.isAdmissionStopped(ROOT_SESSION_ID, "root-1"));
    }

    @Test
    @DisplayName("停止盖住当前受理：解析窗口里到达的停止必须能把这一轮拦下")
    void stopCoversTheAdmissionInFlight() {
        SessionExecutionRegistry registry = new SessionExecutionRegistry();
        registry.beginRoot(ROOT_SESSION_ID, "root-1");

        registry.cancelRoot(ROOT_SESSION_ID);

        assertTrue(registry.isAdmissionStopped(ROOT_SESSION_ID, "root-1"),
                "这一轮还没落库就被停止，受理入口必须据此放弃落库");
    }

    @Test
    @DisplayName("停止之后的新一轮不受旧水位影响：用户再发一条照常受理")
    void laterAdmissionIsNotCoveredByOlderStop() {
        SessionExecutionRegistry registry = new SessionExecutionRegistry();
        registry.beginRoot(ROOT_SESSION_ID, "root-1");
        registry.cancelRoot(ROOT_SESSION_ID);
        registry.finishRoot(ROOT_SESSION_ID, "root-1");

        registry.beginRoot(ROOT_SESSION_ID, "root-2");

        assertFalse(registry.isAdmissionStopped(ROOT_SESSION_ID, "root-2"),
                "新一轮序号更大，旧水位不能连坐 —— 否则停止过一次就再也发不出消息");
    }

    @Test
    @DisplayName("问的不是当前受理的那一轮：一律不算被停止")
    void otherExecutionIsNeverCovered() {
        SessionExecutionRegistry registry = new SessionExecutionRegistry();
        registry.beginRoot(ROOT_SESSION_ID, "root-1");
        registry.cancelRoot(ROOT_SESSION_ID);

        assertFalse(registry.isAdmissionStopped(ROOT_SESSION_ID, "root-other"),
                "迟到的旧受理不能被这一轮的停止误判（它会拿到自己的号）");
    }

    @Test
    @DisplayName("没占位时的停止不覆盖下一次受理")
    void stopWhileIdleDoesNotCoverNextAdmission() {
        SessionExecutionRegistry registry = new SessionExecutionRegistry();
        registry.cancelRoot(ROOT_SESSION_ID);

        registry.beginRoot(ROOT_SESSION_ID, "root-1");

        assertFalse(registry.isAdmissionStopped(ROOT_SESSION_ID, "root-1"),
                "空闲时点的停止没有对象，不能顺手把下一条新消息也判成停止");
    }

    @Test
    @DisplayName("自动接续同样领号：不领号就会被空水位误判成「已停止」")
    void automaticRootAlsoTakesASequence() {
        SessionExecutionRegistry registry = new SessionExecutionRegistry();
        registry.beginRoot(ROOT_SESSION_ID, "root-1");
        registry.finishRoot(ROOT_SESSION_ID, "root-1");

        assertTrue(registry.tryBeginAutomaticRoot(ROOT_SESSION_ID, "auto-1"),
                "根已释放且未挂起，自动接续可以登记");
        // 自动接续若不领号，admittedSequence 会停在 0，而水位默认也是 0，0 >= 0 直接判成已停止。
        assertFalse(registry.isAdmissionStopped(ROOT_SESSION_ID, "auto-1"));
    }
}
