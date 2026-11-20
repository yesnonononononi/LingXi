package com.summit.dp.stats.application.service.impl;

import com.summit.ddd.application.vo.Result;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.stats.application.service.ActivityStatsQueryService;
import com.summit.dp.stats.application.vo.DailyActivityPointVO;
import com.summit.dp.stats.application.vo.DailyActivityVO;
import com.summit.dp.stats.domain.model.ActivityMetric;
import com.summit.dp.stats.domain.model.DailyActivityStat;
import com.summit.dp.stats.domain.repository.ActivityStatsRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

@Service
@RequiredArgsConstructor
@Slf4j
public class ActivityStatsQueryServiceImpl implements ActivityStatsQueryService {

    /** 年份下界：客户端只查自己的生活记录，超出这个范围只会是参数错了。 */
    private static final int MIN_YEAR = 2000;
    /** 年份上界：同样用于挡住明显的脏参数。 */
    private static final int MAX_YEAR = 2100;
    /** 时区偏移取值范围（-12:00 ~ +14:00），与 IANA 时区的实际边界一致。 */
    private static final int MIN_TZ_OFFSET_MINUTES = -720;
    private static final int MAX_TZ_OFFSET_MINUTES = 840;

    private final ActivityStatsRepository repository;

    @Override
    public Result<DailyActivityVO> dailyActivity(Integer year, String metric, Integer tzOffsetMinutes) {
        int resolvedYear = year == null ? LocalDate.now().getYear() : year;
        throwIf(resolvedYear < MIN_YEAR || resolvedYear > MAX_YEAR, "查询年份超出可用范围");

        ActivityMetric resolvedMetric = resolveMetric(metric);
        int resolvedOffset = tzOffsetMinutes == null ? currentSystemOffsetMinutes() : tzOffsetMinutes;
        throwIf(resolvedOffset < MIN_TZ_OFFSET_MINUTES || resolvedOffset > MAX_TZ_OFFSET_MINUTES,
                "时区偏移超出可用范围");

        // 本地零点换算成**瞬时**再交给仓储：库里的 create_time 是 UTC 墙钟，
        // 而本工程的 LocalDateTime 入参会按 JVM 时区再换一次瞬时，用 LocalDateTime 传边界
        // 会让查询窗口整体偏掉一个时区（东八区实测差 8 小时，把上一年的最后一条捞进本年）。
        ZoneOffset zoneOffset = ZoneOffset.ofTotalSeconds(resolvedOffset * 60);
        Instant fromUtc = LocalDate.of(resolvedYear, 1, 1).atStartOfDay().toInstant(zoneOffset);
        Instant toUtc = LocalDate.of(resolvedYear + 1, 1, 1).atStartOfDay().toInstant(zoneOffset);

        List<DailyActivityStat> stats = repository.countDailyActivity(
                resolvedMetric, fromUtc, toUtc, resolvedOffset);

        long total = 0L;
        long maxCount = 0L;
        for (DailyActivityStat stat : stats) {
            total += stat.count();
            maxCount = Math.max(maxCount, stat.count());
        }

        // 转成 int 而不是让 Long 走进 JSON：Long 会被序列化成字符串，
        // 前端拿到 "27" 后每次比较都靠隐式转换，属于「碰巧能跑」的代码。
        // toIntExact 在真溢出时直接抛，不做静默截断——一年内的计数不该接近 int 上限。
        List<DailyActivityPointVO> points = stats.stream()
                .map(stat -> new DailyActivityPointVO(stat.day(), Math.toIntExact(stat.count())))
                .toList();
        log.debug("活动热力图查询: year={}, metric={}, tzOffset={}, days={}, total={}",
                resolvedYear, resolvedMetric.code(), resolvedOffset, points.size(), total);
        return Result.success(new DailyActivityVO(resolvedYear, resolvedMetric.code(),
                resolvedOffset, Math.toIntExact(total), Math.toIntExact(maxCount), points));
    }

    private ActivityMetric resolveMetric(String metric) {
        if (metric == null || metric.isBlank()) {
            return ActivityMetric.USER_MESSAGE;
        }
        for (ActivityMetric candidate : ActivityMetric.values()) {
            if (candidate.code().equals(metric)) {
                return candidate;
            }
        }
        throw new ClientException("不支持的活动统计口径: " + metric);
    }

    private int currentSystemOffsetMinutes() {
        // 客户端是与界面同机的本地服务，本机时区就是用户时区；前端仍会显式传参，
        // 这里只作为缺省兜底，避免不传参时静默按 UTC 切天。
        return ZoneId.systemDefault().getRules().getOffset(LocalDateTime.now()).getTotalSeconds() / 60;
    }

    private void throwIf(boolean condition, String err) {
        if (condition) {
            throw new ClientException(err);
        }
    }
}
