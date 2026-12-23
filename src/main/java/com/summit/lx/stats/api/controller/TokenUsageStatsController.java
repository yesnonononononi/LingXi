package com.summit.lx.stats.api.controller;

import com.summit.ddd.application.vo.Result;
import com.summit.lx.stats.application.query.TokenUsageBreakdownQuery;
import com.summit.lx.stats.application.query.TokenUsageStatsQuery;
import com.summit.lx.stats.application.service.TokenUsageStatsService;
import com.summit.lx.stats.application.vo.DailyTokenUsageVO;
import com.summit.lx.stats.application.vo.TokenUsageBreakdownVO;
import com.summit.lx.stats.application.vo.TokenUsageSummaryVO;
import com.summit.lx.stats.domain.model.TokenUsageGroupBy;
import com.summit.lx.stats.domain.model.TokenUsageRange;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Token 用量接口：设置页统计条、活动热力图与用量分布的数据来源。 */
@RestController
@RequestMapping("/stats")
@Tag(name = "Token 统计", description = "用户维度的累计用量、每日用量与分布")
@RequiredArgsConstructor
public class TokenUsageStatsController {

    private final TokenUsageStatsService statsService;

    /**
     * 读累计用量读数。
     *
     * <p>两个口径参数都可省：省了读 {@code settings.json} 的 {@code profileStats}。
     * 它们必须能按次切换 —— 开关「是否剔除定时任务与子代理」、换业务时区都是同一本账的
     * 不同问法，藏在设置里只能等重启才生效。</p>
     */
    @Operation(summary = "累计 Token 用量")
    @GetMapping("/token-usage")
    public Result<TokenUsageSummaryVO> tokenUsage(
            @RequestParam(required = false) Boolean includeAutomation,
            @RequestParam(required = false) String timeZone) {
        return statsService.currentSummary(new TokenUsageStatsQuery(includeAutomation, timeZone));
    }

    /**
     * 读某一年逐日的 Token 用量（活动热力图数据源）。
     *
     * <p>窗口是自然年，默认取生效业务时区的当年；{@code year} 只在翻年对照时需要。
     * 切天发生在读侧（按 UTC 终态时刻 + 生效时区），所以换时区等于整张图重新切天。</p>
     */
    @Operation(summary = "每日 Token 用量")
    @GetMapping("/daily-tokens")
    public Result<DailyTokenUsageVO> dailyTokens(
            @RequestParam(required = false) Integer year,
            @RequestParam(required = false) Boolean includeAutomation,
            @RequestParam(required = false) String timeZone) {
        return statsService.dailyUsage(year, new TokenUsageStatsQuery(includeAutomation, timeZone));
    }

    /**
     * 读用量分布：按模型或按工作区分组，窗口 7D / 30D / ALL。
     *
     * <p>{@code groupBy} 与 {@code range} 的非法取值直接失败并说明可选值，不静默回落 ——
     * 回落会让调用方以为参数生效了。</p>
     */
    @Operation(summary = "Token 用量分布")
    @GetMapping("/token-breakdown")
    public Result<TokenUsageBreakdownVO> tokenBreakdown(
            @RequestParam(required = false) String groupBy,
            @RequestParam(required = false) String range,
            @RequestParam(required = false) Boolean includeAutomation,
            @RequestParam(required = false) String timeZone,
            @RequestParam(required = false) Integer limit) {
        return statsService.breakdown(new TokenUsageBreakdownQuery(
                TokenUsageGroupBy.parse(groupBy), TokenUsageRange.parse(range),
                new TokenUsageStatsQuery(includeAutomation, timeZone), limit));
    }

    /**
     * 重置 Token 用量统计：清空用户维度账本，累计用量 / 热力图 / 用量分布一起归零。
     *
     * <p>只清统计账本，会话、轮次与单会话审计明细都不动；清空后新发生的轮次照常计入。</p>
     */
    @Operation(summary = "重置 Token 用量统计")
    @PostMapping("/token-usage/reset")
    public Result<Void> resetTokenUsage() {
        return statsService.resetUsage();
    }
}
