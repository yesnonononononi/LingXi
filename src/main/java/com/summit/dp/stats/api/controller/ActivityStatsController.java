package com.summit.dp.stats.api.controller;

import com.summit.ddd.application.vo.Result;
import com.summit.dp.stats.application.service.ActivityStatsQueryService;
import com.summit.dp.stats.application.vo.DailyActivityVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 活动统计接口：客户端热力图的数据来源。 */
@RestController
@RequestMapping("/stats")
@Tag(name = "活动统计", description = "按天聚合的使用记录")
@RequiredArgsConstructor
public class ActivityStatsController {

    private final ActivityStatsQueryService queryService;

    /**
     * 查某一年的每日活动。
     *
     * <p>{@code tzOffsetMinutes} 由前端按本机时区传上来：切天边界必须在最靠近数据的地方定，
     * 让后端去猜客户端时区会在跨时区双开时算错。</p>
     */
    @Operation(summary = "年度每日活动")
    @GetMapping("/daily-activity")
    public Result<DailyActivityVO> dailyActivity(@RequestParam(required = false) Integer year,
                                                 @RequestParam(required = false) String metric,
                                                 @RequestParam(required = false) Integer tzOffsetMinutes) {
        return queryService.dailyActivity(year, metric, tzOffsetMinutes);
    }
}
