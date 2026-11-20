package com.summit.dp.stats.infrastructure.listener;

import com.summit.core.conversation.event.ExecutionCancelledEvent;
import com.summit.core.conversation.event.ExecutionCompleteEvent;
import com.summit.core.conversation.event.ExecutionErrorEvent;
import com.summit.core.runtime.RuntimeListener;
import com.summit.dp.stats.application.service.TokenUsageStatsService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;

/**
 * 终态事件 → 请求一次 Token 用量结算。
 *
 * <p><b>为什么挂在事件上而不是收口脚本里</b>：事件天然覆盖主执行与子执行（子执行的终态同样
 * 会发事件），不需要额外枚举「哪些执行算进用户总量」。收口脚本那条路只覆盖「检查点提交后
 * 的补偿」，漏掉纯事件路径。</p>
 *
 * <p><b>为什么不用事件里的 {@code tokenInfo}</b>：那个值属于「这一次发言」，
 * 我们要的是「历史上的全部」。把结算做成「拿库里的权威值跟账本对账」，事件只充当
 * 「该看一眼了」的铃铛 —— 铃铛响几次都不影响结果，这也正是它能安全挂在这三条重复可达的
 * 路径上的原因。</p>
 *
 * <p><b>顺序排在轮次监听器之后</b>：用量先由 {@code ChatTurnRuntimeListener} 落到
 * {@code chat_turn}，再通知结算才读得到值。虽然结算本身是异步的、晚一点读也能读到，
 * 但没有理由把顺序留给运气。</p>
 *
 * <p><b>异常一律不外抛</b>：本类只是统计的触发器，失败不该影响终态通知链上的其它观察者。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TokenUsageRuntimeListener implements RuntimeListener {

    /** 排在 {@code ChatTurnRuntimeListener}（{@code HIGHEST_PRECEDENCE}）之后。 */
    private static final int ORDER = Ordered.HIGHEST_PRECEDENCE + 100;

    private final TokenUsageStatsService statsService;

    @Override
    public int order() {
        return ORDER;
    }

    @Override
    public void onExecutionCompleted(ExecutionCompleteEvent event) {
        requestRefresh();
    }

    @Override
    public void onExecutionError(ExecutionErrorEvent event) {
        requestRefresh();
    }

    @Override
    public void onExecutionCancelled(ExecutionCancelledEvent event) {
        requestRefresh();
    }

    /** 统计触发器失败只记日志：下一次终态会重新对账，快照是可重算的缓存。 */
    private void requestRefresh() {
        try {
            statsService.requestRefresh();
        } catch (RuntimeException failure) {
            log.warn("请求 Token 用量结算失败（不影响终态通知）: error={}", failure.toString());
        }
    }
}
