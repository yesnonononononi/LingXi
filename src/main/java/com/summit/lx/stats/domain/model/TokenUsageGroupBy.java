package com.summit.lx.stats.domain.model;

import com.summit.lx.shared.exception.ClientException;

/** 用量分布的分组维度。 */
public enum TokenUsageGroupBy {

    /** 按轮次实际执行模型分组。 */
    MODEL,
    /** 按会话绑定工作区分组。 */
    WORKSPACE;

    /**
     * 解析查询参数；不支持的值明确失败，不静默回落成 MODEL。
     *
     * @param raw 入参原文
     * @return 分组维度
     */
    public static TokenUsageGroupBy parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return MODEL;
        }
        String normalized = raw.trim().toUpperCase();
        for (TokenUsageGroupBy value : values()) {
            if (value.name().equals(normalized)) {
                return value;
            }
        }
        throw new ClientException("不支持的分组维度: " + raw + "（可选 MODEL / WORKSPACE）");
    }
}
