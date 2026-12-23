package com.summit.dp.stats.application.query;

/**
 * 统计读侧的公共口径参数：两个字段都可省，省了读 {@code settings.json} 的 {@code profileStats} 分组。
 *
 * <p><b>为什么参数化得明明白白</b>：口径（是否计入定时任务与子代理）与切天时区都必须能按次切换 ——
 * 它们决定同一本账算出来的数字，藏在设置里只能等用户重启才生效。参数与配置同口径解析同一份
 * 归一逻辑（{@code ProfileStats#resolved}），不存在两套默认值。</p>
 *
 * @param includeAutomation 是否计入定时任务与子代理；{@code null} 表示读配置
 * @param timeZone          业务时区（{@code SYSTEM} 或 IANA ID）；{@code null} 表示读配置
 */
public record TokenUsageStatsQuery(Boolean includeAutomation, String timeZone) {

    /** 全按配置：controller 与不传参的调用方用。 */
    public static TokenUsageStatsQuery defaults() {
        return new TokenUsageStatsQuery(null, null);
    }
}
