package com.summit.lx.workflow.infrastructure.scheduled;

import com.summit.lx.workflow.domain.scheduled.model.CronTrigger;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;

/**
 * cron 格点计算的 Spring 实现：5 段表达式补秒位 0 后交给 {@link CronExpression} 解析。
 *
 * <p>领域接口 {@link CronTrigger} 是唯一依赖面，领域模型与聚合不再引 Spring 的解析器。</p>
 */
@Component
public class SpringCronTrigger implements CronTrigger {

    @Override
    public Instant nextAfter(String expression, ZoneId zone, Instant reference) {
        ZonedDateTime next = parse(expression).next(reference.atZone(zone));
        return next == null ? null : next.toInstant();
    }

    /** 秒位固定补 0：5 段表达式在 Spring 侧等价于「每分 0 秒」，与 5 秒扫描粒度相容。 */
    private static CronExpression parse(String normalized) {
        try {
            return CronExpression.parse("0 " + normalized);
        } catch (IllegalArgumentException invalid) {
            throw new IllegalArgumentException("cron 表达式非法: " + invalid.getMessage());
        }
    }
}
