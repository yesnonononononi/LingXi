package com.summit.dp.workflow.infrastructure.lifecycle.startup;

import com.summit.dp.stats.application.service.TokenUsageStatsService;
import com.summit.dp.turn.application.service.ChatTurnService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * 轮次收尸钩子：与 {@code ExecutionStartupReaper} 同时机、同口径。
 *
 * <p><b>为什么必须有</b>：进程崩溃重启后，仍停留在 ACCEPTED / RUNNING 的轮次没有任何线程再
 * 负责收尾；不收口就会永远显示「执行中」。这与框架 execution 的孤儿收尸是**同一件事的两半** ——
 * 只收口 execution 而不收口 chat_turn，历史里就会出现「轮次说在跑、执行早就没了」。</p>
 *
 * <p><b>安全边界</b>：只命中 ACCEPTED / RUNNING。WAITING 代表「挂起待审批 / 待恢复」，
 * 必须保留 —— 误标失败会让「待恢复」入口消失，用户再也恢复不了那次执行。
 * 已终态的行同样不在条件内，幂等。</p>
 *
 * <p>两个收尸钩子互相独立（不同表、无先后依赖），因此各自监听启动完成事件即可。</p>
 *
 * <p><b>收尸之后必须请账本对一次账</b>：崩溃轮次的用量由每轮滚动落库
 * （{@code TurnUsageCheckpointInterceptor}）留在 {@code chat_turn} 上，但用户账本的结算要求
 * 「有结束时间」—— 结束时间正是本钩子这一步补的。若不在这里主动触发结算，这些用量要等到用户
 * 下一次提问（任意终态事件）才会被并入累计，表现为「重启后统计面板还是少那一段」。
 * 结算本身是对账（拿库里当前值比账本已计入值），多触发一次只是多算一次差值为 0。</p>
 */
@Slf4j
@Component
@Order(200)
@RequiredArgsConstructor
public class ChatTurnStartupReaper implements ApplicationListener<ApplicationReadyEvent> {

    private final ChatTurnService chatTurnService;
    /** 崩溃轮次补齐结束时间后把它们并进用户账本；统计是缓存，取不到不影响收尸。 */
    private final TokenUsageStatsService tokenUsageStats;

    @Override
    public void onApplicationEvent(@NonNull ApplicationReadyEvent event) {
        int reaped = chatTurnService.reapOrphans();
        log.info("chat_turn 表遗留 ACCEPTED/RUNNING 已收口为 FAILED，共 {} 行", reaped);
        if (reaped > 0) {
            requestSettle();
        }
    }

    /** 结算失败只记日志：权威用量在 {@code chat_turn} 上，下一次任意终态都会重新对账。 */
    private void requestSettle() {
        try {
            tokenUsageStats.requestRefresh();
        } catch (RuntimeException failure) {
            log.warn("崩溃轮次收尸后请求 Token 结算失败（不影响收尸）: error={}", failure.toString());
        }
    }
}
