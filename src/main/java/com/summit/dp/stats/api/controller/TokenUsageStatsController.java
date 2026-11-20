package com.summit.dp.stats.api.controller;

import com.summit.ddd.application.vo.Result;
import com.summit.dp.stats.application.service.TokenUsageStatsService;
import com.summit.dp.stats.application.vo.TokenUsageSummaryVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Token 累计用量接口：设置页统计条的数据来源。 */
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
}
