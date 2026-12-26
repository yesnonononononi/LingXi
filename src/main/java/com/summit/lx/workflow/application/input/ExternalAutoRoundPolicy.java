package com.summit.lx.workflow.application.input;

import com.summit.lx.session.application.event.SessionsPurgedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 外部 ACP 指挥者的连续自动续跑轮次上限策略（等价于本地检查点属性 {@link InputAutomationPolicy#AUTO_ROUNDS}）。
 *
 * <p><b>为什么独立成类</b>：既要被 {@link InputTurnContinuation} 在自动续跑时判上限与递增，
 * 又要被 {@code ExternalRootExecutor} 在人工发起新轮时清零；拆出后彻底断开
 * {@code ExternalRootExecutor → InputTurnContinuation → PreparedChatExecutor → ExternalRootExecutor} 的依赖环。</p>
 *
 * <p><b>生命周期</b>：
 * <ul>
 *   <li>谁置位/递增：{@link InputTurnContinuation#continueExternalTurn} 成功受理一轮自动续跑时按 {@code sessionId} 递增 1；</li>
 *   <li>谁清除：用户发起新一轮人工对话时由 {@code ExternalRootExecutor} 调用 {@link #reset} 清零，
 *       会话被清理时随 {@link SessionsPurgedEvent} 清除；</li>
 *   <li>清不掉会怎样：最多达到 {@link InputAutomationPolicy#MAX_AUTO_ROUNDS}（3 轮）后停止自动续跑，
 *       用户发送下一条消息立即清零恢复，既防无限空转也不会永久锁死；</li>
 *   <li>进程重启后：计数仅驻留内存，进程重启后自动归零（对「防无限空转」定位可接受，不落库）。</li>
 * </ul></p>
 */
@Component
public class ExternalAutoRoundPolicy {

    private final Map<Long, Integer> autoRoundsBySession = new ConcurrentHashMap<>();

    /** 该会话是否已达到连续自动续跑轮次上限。 */
    public boolean isLimitReached(long sessionId) {
        return autoRoundsBySession.getOrDefault(sessionId, 0) >= InputAutomationPolicy.MAX_AUTO_ROUNDS;
    }

    /** 记录一次成功受理的自动续跑并返回最新轮次。 */
    public int recordAutoRound(long sessionId) {
        return autoRoundsBySession.merge(sessionId, 1, Integer::sum);
    }

    /** 人工发起新一轮外部对话时清零自动续跑计数。 */
    public void reset(long sessionId) {
        autoRoundsBySession.remove(sessionId);
    }

    /** 会话被清理时一并回收计数，避免常驻内存泄漏。 */
    @EventListener
    public void onSessionsPurged(SessionsPurgedEvent event) {
        if (event == null) {
            return;
        }
        for (Long sessionId : event.sessionIds()) {
            if (sessionId != null) {
                autoRoundsBySession.remove(sessionId);
            }
        }
    }
}
