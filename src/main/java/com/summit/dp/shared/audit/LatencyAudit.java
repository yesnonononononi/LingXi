package com.summit.dp.shared.audit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 首发延迟审计打点：「点击发送 → 首字上屏」拆成阶段耗时，一行一个阶段点。
 *
 * <p><b>为什么 DEBUG 而不是 INFO</b>：root 是 INFO，用 DEBUG 就等于「默认零成本、按需开启」，
 * 不需要改 logback 配置，也不用担心常开的审计日志把 backend.log 冲掉。
 * 开启：启动参数 {@code --logging.level.com.summit.dp.audit.latency=DEBUG}。</p>
 *
 * <p><b>为什么归并键是两个</b>：受理阶段只有 {@code commandId}（前端生成），执行阶段只有
 * {@code executionId}（后端 prepare 时生成）。两段靠「同时带两个键的那一行」做别名连接，
 * 因此不要只记其中一个就去掉另一个。</p>
 */
public final class LatencyAudit {

    /** 独立 logger：只受自己那条 level 开关控制，不与业务日志混在一起。 */
    public static final String LOGGER_NAME = "com.summit.dp.audit.latency";

    private static final Logger LOG = LoggerFactory.getLogger(LOGGER_NAME);

    private LatencyAudit() {
    }

    /**
     * 记录一个不带执行身份的阶段点。
     *
     * @param trace 归并键：受理阶段传 commandId，执行阶段传 executionId
     * @param point 阶段点名称，聚合脚本按它做减法
     */
    public static void point(String trace, String point) {
        point(trace, point, null, null);
    }

    /**
     * 记录一个阶段点。
     *
     * @param trace 归并键：受理阶段传 commandId，执行阶段传 executionId
     * @param point 阶段点名称，聚合脚本按它做减法
     * @param exec  已拿到的 executionId；未知传 null
     * @param extra 追加字段，形如 {@code turn=123}；无则 null
     */
    public static void point(String trace, String point, String exec, String extra) {
        if (trace == null || !LOG.isDebugEnabled()) {
            return;
        }
        StringBuilder line = new StringBuilder(96)
                .append("首发延迟: trace=").append(trace)
                .append(", pt=").append(point)
                .append(", ts=").append(System.currentTimeMillis());
        if (exec != null) {
            line.append(", exec=").append(exec);
        }
        if (extra != null) {
            line.append(", ").append(extra);
        }
        LOG.debug(line.toString());
    }
}
