package com.summit.dp.stats.domain.repository;

import com.summit.dp.stats.domain.model.ActivityMetric;
import com.summit.dp.stats.domain.model.DailyActivityStat;

import java.time.Instant;
import java.util.List;

/**
 * 活动统计的只读查询口。
 *
 * <p><b>刻意不继承 {@code RepositoryTemplate}</b>：那是实体聚合的 CRUD 契约，而这里返回的是
 * 聚合投影（GROUP BY 的结果行），没有身份、没有 save/delete/分页语义。硬接上去就得为它
 * 编造 {@code toPO()}——把统计结果反写成一条 session_message 是彻底的语义错乱。</p>
 *
 * <p>本读模型直接读 {@code session_message} 而不经过 session 域：CQRS 的读侧跨表取数是正常
 * 形态，强行让 session 域提供聚合方法反而会把它变成上帝对象。</p>
 */
public interface ActivityStatsRepository {

    /**
     * 按本地日历日聚合某一年内的活动次数。
     *
     * @param metric         统计口径
     * @param fromUtc        年范围起点（瞬时，含）
     * @param toUtc          年范围终点（瞬时，不含）
     * @param tzOffsetMinutes UTC 换算到本地要加的分钟数（东八区 = 480）
     * @return 只含有活动的天，按日期升序
     */
    List<DailyActivityStat> countDailyActivity(ActivityMetric metric,
                                               Instant fromUtc,
                                               Instant toUtc,
                                               int tzOffsetMinutes);
}
