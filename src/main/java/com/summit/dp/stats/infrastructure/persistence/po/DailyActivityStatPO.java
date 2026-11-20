package com.summit.dp.stats.infrastructure.persistence.po;

import lombok.Data;

/**
 * 活动聚合的一行投影（不是 session_message 的完整持久化对象）。
 *
 * <p>{@code statDay} 用 String 而不是 LocalDate：SQL 侧已经按本地日切成
 * {@code yyyy-MM-dd} 文本，再走一次时间类型处理器只会多一层「日期 ↔ 时区」的猜测，
 * 而分组边界必须精确，不能有猜测空间。</p>
 */
@Data
public class DailyActivityStatPO {
    private String statDay;
    private Long statCount;
}
