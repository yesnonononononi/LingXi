package com.summit.lx.workflow.domain.scheduled;

import com.summit.lx.workflow.domain.scheduled.model.CronTrigger;
import org.springframework.scheduling.support.CronExpression;

import java.time.ZonedDateTime;

/**
 * 测试用 cron 格点计算：与基础设施实现同一口径（Spring {@code CronExpression}，秒位补 0）。
 *
 * <p>放在测试源里，领域模型本身仍然不引 Spring。</p>
 */
public final class CronTriggerTestSupport {

    public static final CronTrigger SPRING = (expression, zone, reference) -> {
        ZonedDateTime next = CronExpression.parse("0 " + expression).next(reference.atZone(zone));
        return next == null ? null : next.toInstant();
    };

    private CronTriggerTestSupport() {
    }
}
