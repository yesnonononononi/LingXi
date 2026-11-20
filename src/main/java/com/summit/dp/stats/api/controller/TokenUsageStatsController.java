package com.summit.dp.stats.api.controller;

import com.summit.ddd.application.vo.Result;
import com.summit.dp.stats.application.service.TokenUsageStatsService;
import com.summit.dp.stats.application.vo.DailyTokenUsageVO;
import com.summit.dp.stats.application.vo.TokenUsageSummaryVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Token 用量接口：设置页统计条与活动热力图的数据来源。 */
@RestController
@RequestMapping("/stats")
@Tag(name = "Token 统计", description = "用户维度的累计用量与派生指标")
@RequiredArgsConstructor
public class TokenUsageStatsController {

    private final TokenUsageStatsService statsService;

    /**
     * 读累计用量快照。
     *
     * <p>不加时区参数：快照在结算时已经按本机时区切成「本地日」（桌面端服务与用户同机），
     * 读侧只做「连续天数 / 今日已用」的断档修正，不需要重新定义切天边界。</p>
     */
    @Operation(summary = "累计 Token 用量")
    @GetMapping("/token-usage")
    public Result<TokenUsageSummaryVO> tokenUsage() {
        return statsService.currentSummary();
    }

    /**
     * 读今年逐日的 Token 用量（活动热力图数据源）。
     *
     * <p><b>有意不接任何参数</b>：口径只有 Token 用量这一档，窗口固定今年，切天发生在结算时
     * （{@code token_usage_ledger.stat_day} 已是本地日）。三个维度全都不可自由组合，
     * 参数化它们只会给「传错」留接口——传个去年、传个时区，后端除了忽略它别无选择，
     * 而调用方会以为自己生效了。</p>
     */
    @Operation(summary = "今年每日 Token 用量")
    @GetMapping("/daily-tokens")
    public Result<DailyTokenUsageVO> dailyTokens() {
        return statsService.currentYearDailyUsage();
    }
}
