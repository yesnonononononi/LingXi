package com.summit.dp.stats.infrastructure.persistence.mapper;

import com.summit.dp.stats.infrastructure.persistence.po.TokenUsageCalendarPO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface TokenUsageCalendarMapper {

    /**
     * 按本地日聚合 Token 用量。
     *
     * <p>三个细节都不能省：</p>
     * <ul>
     *   <li><b>边界传字符串</b>：{@code stat_day} 是 {@code VARCHAR(10)} 的 {@code yyyy-MM-dd}，
     *       字典序就是时间序，直接比字符串既能走 {@code idx_token_usage_ledger_day}，
     *       也不会撞上「{@code LocalDate} 用什么类型处理器」这个问题。传 {@code Instant}
     *       反而会引入一次隐式时区换算——这正是旧实现要写 {@code DATEADD} 派生表的原因。</li>
     *   <li><b>半开区间</b>：{@code >= from AND < to}，跨年那天不会两边都算。</li>
     *   <li><b>{@code HAVING SUM(...) > 0}</b>：账本里存在用量为 0 的轮次（未采集到用量但这轮
     *       确实发生过）。若把它们算成活跃日，连续天数会虚高，热力图也会亮一格「0 token」。</li>
     * </ul>
     */
    @Select("SELECT l.stat_day AS stat_day, SUM(l.total_tokens) AS stat_total"
            + " FROM token_usage_ledger l"
            + " WHERE l.stat_day >= #{fromDay}"
            + " AND l.stat_day < #{toExclusiveDay}"
            + " GROUP BY l.stat_day"
            + " HAVING SUM(l.total_tokens) > 0"
            + " ORDER BY l.stat_day")
    List<TokenUsageCalendarPO> findDailyTotals(@Param("fromDay") String fromDay,
                                               @Param("toExclusiveDay") String toExclusiveDay);
}
