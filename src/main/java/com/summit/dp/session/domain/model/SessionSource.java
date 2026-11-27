package com.summit.dp.session.domain.model;

/**
 * 会话创建来源枚举：区分普通交互会话与定时任务自动派生的审计会话。
 */
public enum SessionSource {
    /** 用户在界面或常规入口发起的交互会话。 */
    USER,
    /** 定时任务每次触发自动创建的独立审计会话。 */
    SCHEDULED;

    /** 宽松解析：空值或未知值回落为 {@link #USER}，兼容历史数据。 */
    public static SessionSource from(String raw) {
        if (raw == null || raw.isBlank()) {
            return USER;
        }
        String normalized = raw.trim().toUpperCase();
        for (SessionSource value : values()) {
            if (value.name().equals(normalized)) {
                return value;
            }
        }
        return USER;
    }
}
