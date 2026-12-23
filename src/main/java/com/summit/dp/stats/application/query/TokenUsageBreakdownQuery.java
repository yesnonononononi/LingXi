package com.summit.dp.stats.application.query;

import com.summit.dp.stats.domain.model.TokenUsageGroupBy;
import com.summit.dp.stats.domain.model.TokenUsageRange;

/**
 * 用量分布的查询入参。
 *
 * @param groupBy 分组维度；空取 {@code MODEL}
 * @param range   时间窗口；空取 {@code 30D}
 * @param scope   口径参数（是否计入自动化、业务时区）
 * @param limit   明细条数上限；空取 8，超过 20 按 20 收口
 */
public record TokenUsageBreakdownQuery(TokenUsageGroupBy groupBy,
                                       TokenUsageRange range,
                                       TokenUsageStatsQuery scope,
                                       Integer limit) {

    /** 明细条数缺省值。 */
    public static final int DEFAULT_LIMIT = 8;
    /** 明细条数上限：再多就不是「分布」而是明细清单了。 */
    public static final int MAX_LIMIT = 20;

    public TokenUsageBreakdownQuery {
        groupBy = groupBy == null ? TokenUsageGroupBy.MODEL : groupBy;
        range = range == null ? TokenUsageRange.LAST_30_DAYS : range;
        scope = scope == null ? TokenUsageStatsQuery.defaults() : scope;
    }

    /** 生效的明细条数上限（缺省 8，越界夹到 1~20）。 */
    public int resolvedLimit() {
        if (limit == null) {
            return DEFAULT_LIMIT;
        }
        return Math.clamp(limit, 1, MAX_LIMIT);
    }
}
