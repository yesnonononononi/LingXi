package com.summit.dp.stats.domain.model;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;

/**
 * 用量分布计算的入参。
 *
 * <p>收成一个值对象：分组维度、时间窗口、生效时区与今日、长尾条数上限、工作区名映射——
 * 摊平成六个参数后每加一个口径都要改签名，且调用点全是位置参数谁也看不出哪个是哪个。</p>
 *
 * @param groupBy        分组维度
 * @param range          时间窗口
 * @param zone           生效业务时区（切天用）
 * @param today          生效业务时区的今日
 * @param limit          明细条数上限，超出部分合并为「其他」
 * @param workspaceNames 工作区目录 → 工作区名（来自 {@code config/workspaces.json}）
 */
public record TokenUsageBreakdownSpec(TokenUsageGroupBy groupBy,
                                      TokenUsageRange range,
                                      ZoneId zone,
                                      LocalDate today,
                                      int limit,
                                      Map<String, String> workspaceNames) {

    public TokenUsageBreakdownSpec {
        limit = Math.max(1, limit);
        workspaceNames = workspaceNames == null ? Map.of() : Map.copyOf(workspaceNames);
    }
}
