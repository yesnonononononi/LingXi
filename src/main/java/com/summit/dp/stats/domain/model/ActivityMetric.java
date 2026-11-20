package com.summit.dp.stats.domain.model;

/**
 * 热力图的统计口径。
 *
 * <p>当前只落地用户提问数：它最接近「我今天用了几次」；AI 行数随回答分段变化、
 * TOOL 行数随任务复杂度放大，都不反映使用频次。</p>
 *
 * <p>不预埋未实现的口径：枚举里多一个常量，前端就会当成已支持并传上来，
 * 实际拿到空数据也不会报错。要加口径就同时加对应的聚合实现。</p>
 */
public enum ActivityMetric {
    USER_MESSAGE("user_message");

    private final String code;

    ActivityMetric(String code) {
        this.code = code;
    }

    /** 对外（HTTP 参数、前端类型）使用的稳定字面量。 */
    public String code() {
        return code;
    }
}
