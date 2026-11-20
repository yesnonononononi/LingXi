package com.summit.dp.stats.infrastructure.repository;

import com.summit.dp.stats.domain.model.DailyTokenUsage;
import com.summit.dp.stats.domain.repository.TokenUsageCalendarRepository;
import com.summit.dp.stats.infrastructure.persistence.mapper.TokenUsageCalendarMapper;
import com.summit.dp.stats.infrastructure.persistence.po.TokenUsageCalendarPO;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;

/** 账本按天聚合的仓储实现：把本地日区间转成 {@code yyyy-MM-dd} 边界，再把投影行转成领域值对象。 */
@Repository
public class TokenUsageCalendarRepositoryImpl implements TokenUsageCalendarRepository {

    private final TokenUsageCalendarMapper mapper;

    public TokenUsageCalendarRepositoryImpl(TokenUsageCalendarMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public List<DailyTokenUsage> findDailyTotals(LocalDate fromDay, LocalDate toExclusiveDay) {
        if (fromDay == null || toExclusiveDay == null) {
            throw new IllegalArgumentException("按天聚合必须给出完整的日区间");
        }
        if (!fromDay.isBefore(toExclusiveDay)) {
            throw new IllegalArgumentException("日区间必须左闭右开且非空: " + fromDay + " ~ " + toExclusiveDay);
        }
        // toIsoString 与 stat_day 的写入格式（LocalDate#toString）是同一份事实，
        // 所以这里不需要再定义一个 DateTimeFormatter —— 两处格式一旦分叉，比较会静默错位。
        // 与 SQL 的 HAVING 是同一道守卫的两层：SQL 那层让零用量的天根本不出库（省一次跨进程传输），
        // 这层保证即使哪天有人去掉 HAVING，领域对象「每日用量必须为正」的不变式也不会被打穿。
        List<TokenUsageCalendarPO> rows = mapper.findDailyTotals(fromDay.toString(), toExclusiveDay.toString());
        return rows.stream()
                .filter(row -> row.getStatDay() != null && row.getStatTotal() != null && row.getStatTotal() > 0L)
                .map(row -> new DailyTokenUsage(row.getStatDay(), row.getStatTotal()))
                .toList();
    }
}
