package com.summit.dp.stats.domain.model;

import com.summit.dp.shared.exception.ClientException;

import java.time.LocalDate;

/**
 * 用量分布的时间窗口：以生效业务时区的「今日」为基准的闭区间。
 *
 * <p>窗口按自然日定义而不是按 UTC 时刻：用户说「近 7 天」指的是七个本地日，
 * 回到时刻区间会把切天差一小时的用户切成 6 天零若干小时。</p>
 */
public enum TokenUsageRange {

    /** 含今天在内的 7 个自然日。 */
    LAST_7_DAYS("7D", 7),
    /** 含今天在内的 30 个自然日。 */
    LAST_30_DAYS("30D", 30),
    /** 不限时间。 */
    ALL("ALL", 0);

    private final String code;
    private final int days;

    TokenUsageRange(String code, int days) {
        this.code = code;
        this.days = days;
    }

    /** 对外回传的窗口标识（{@code 7D} / {@code 30D} / {@code ALL}）。 */
    public String code() {
        return code;
    }

    /**
     * 窗口起点（含）；{@link #ALL} 没有起点，返回 {@code null}。
     *
     * @param today 生效业务时区的今日
     * @return 窗口首日；不限时间时为 {@code null}
     */
    public LocalDate windowStart(LocalDate today) {
        return days == 0 ? null : today.minusDays(days - 1L);
    }

    /** 某一天是否落在窗口内（{@link #ALL} 一律在内；{@code day} 未知时只在不限时间时算在内）。 */
    public boolean covers(LocalDate day, LocalDate today) {
        if (days == 0) {
            return true;
        }
        if (day == null) {
            return false;
        }
        return !day.isBefore(windowStart(today)) && !day.isAfter(today);
    }

    /**
     * 解析查询参数；空值取 {@code 30D}（本接口最常见的默认视角），非法值明确失败。
     *
     * @param raw 入参原文
     * @return 时间窗口
     */
    public static TokenUsageRange parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return LAST_30_DAYS;
        }
        String normalized = raw.trim().toUpperCase();
        for (TokenUsageRange value : values()) {
            if (value.code.equals(normalized) || value.name().equals(normalized)) {
                return value;
            }
        }
        throw new ClientException("不支持的时间窗口: " + raw + "（可选 7D / 30D / ALL）");
    }
}
