package com.summit.dp.stats.domain.model;

/**
 * 某一天的 Token 用量（热力图的一个格子，也是峰值与连续天数的计算单元）。
 *
 * <p><b>为什么 {@code day} 是字符串而不是 {@code LocalDate}</b>：它的来源是
 * {@code token_usage_ledger.stat_day}——结算时按本机时区切好的 {@code yyyy-MM-dd}。
 * 转成 {@code LocalDate} 再转回来只会多两次失败机会（解析失败就整天消失），
 * 而 {@code yyyy-MM-dd} 的字典序本身就是时间序，比较与排序都不需要解析。</p>
 *
 * <p>只表示有实际用量的天：零用量的天不入账（结算侧 {@code HAVING} 已过滤），
 * 补零是渲染层的事。否则「打开软件没提问」会被算成活跃日，连续天数直接虚高。</p>
 *
 * @param day    本地日历日，形如 {@code 2026-01-03}
 * @param tokens 当天合计 Token 用量，恒大于 0
 */
public record DailyTokenUsage(String day, long tokens) {

    public DailyTokenUsage {
        if (day == null || day.isBlank()) {
            throw new IllegalArgumentException("每日用量的日期不能为空");
        }
        if (tokens <= 0L) {
            // 零用量的一行没有任何信息量；让它进来只会让「这天算不算活跃」变成两套口径。
            throw new IllegalArgumentException("每日用量的 token 数必须为正: " + tokens);
        }
    }
}
