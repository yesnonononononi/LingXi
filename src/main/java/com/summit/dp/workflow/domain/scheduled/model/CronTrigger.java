package com.summit.dp.workflow.domain.scheduled.model;

import java.time.Instant;
import java.time.ZoneId;

/**
 * cron 日历格点计算：领域只声明能力，解析实现落在基础设施层（Spring {@code CronExpression}），
 * 领域模型与聚合因此不依赖 Spring。
 */
public interface CronTrigger {

    /**
     * 参考时刻之后的下一个格点。
     *
     * @param expression 已归一化的 5 段 cron 表达式（分 时 日 月 周）
     * @param zone       业务时区
     * @param reference  参考时刻
     * @return 下一个触发点；表达式已无后续格点时返回 {@code null}
     * @throws IllegalArgumentException 表达式非法，或实现了不支持的字段语法
     */
    Instant nextAfter(String expression, ZoneId zone, Instant reference);
}
