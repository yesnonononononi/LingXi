package com.summit.dp.stats.infrastructure.persistence.po;

import lombok.Data;

/**
 * 「本地日 → Token 合计」的聚合投影行。
 *
 * <p>{@code statTotal} 用包装类型 {@code Long}：{@code SUM()} 在没有匹配行时返回
 * {@code NULL}，而 {@code GROUP BY} 的行只可能来自有匹配的分组。用包装类型是为了让
 * 「数据库没给值」保持可辨识，不靠基本类型的 0 去冒充。</p>
 */
@Data
public class TokenUsageCalendarPO {

    /** 本地日（{@code yyyy-MM-dd}），即 {@code token_usage_ledger.stat_day}。 */
    private String statDay;

    /** 当天合计 Token 用量。 */
    private Long statTotal;
}
