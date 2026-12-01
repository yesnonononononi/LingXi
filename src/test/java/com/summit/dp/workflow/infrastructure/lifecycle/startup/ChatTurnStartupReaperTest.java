package com.summit.dp.workflow.infrastructure.lifecycle.startup;

import com.summit.dp.stats.application.service.TokenUsageStatsService;
import com.summit.dp.turn.application.service.ChatTurnService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.event.ApplicationReadyEvent;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 收尸钩子：收口了崩溃残留轮次之后必须请账本对一次账。
 *
 * <p>崩溃轮次的用量由轮末滚动落库留在 {@code chat_turn} 上，但结算要求「有结束时间」，
 * 而结束时间正是收尸这一步补的 —— 不在收尸后触发结算，这些用量要等用户下一次提问才入账。</p>
 */
class ChatTurnStartupReaperTest {

    private final ChatTurnService chatTurnService = mock(ChatTurnService.class);
    private final TokenUsageStatsService statsService = mock(TokenUsageStatsService.class);
    private final ChatTurnStartupReaper reaper = new ChatTurnStartupReaper(chatTurnService, statsService);

    @Test
    @DisplayName("收口了崩溃轮次：补完结束时间立刻请求一次结算")
    void requestsSettlementAfterReaping() {
        when(chatTurnService.reapOrphans()).thenReturn(2);

        reaper.onApplicationEvent(mock(ApplicationReadyEvent.class));

        verify(statsService).requestRefresh();
    }

    @Test
    @DisplayName("没有崩溃轮次：不打扰结算（省掉一次无差值的对账）")
    void skipsSettlementWhenNothingWasReaped() {
        when(chatTurnService.reapOrphans()).thenReturn(0);

        reaper.onApplicationEvent(mock(ApplicationReadyEvent.class));

        verify(statsService, never()).requestRefresh();
    }

    @Test
    @DisplayName("结算触发失败只记日志：不影响收尸本身")
    void settleFailureDoesNotBreakReaping() {
        when(chatTurnService.reapOrphans()).thenReturn(1);
        org.mockito.Mockito.doThrow(new IllegalStateException("执行器已关闭"))
                .when(statsService).requestRefresh();

        reaper.onApplicationEvent(mock(ApplicationReadyEvent.class));

        verify(chatTurnService).reapOrphans();
        verify(statsService).requestRefresh();
    }
}
