package com.summit.dp.turn.infrastructure.persistence.po;

import lombok.Data;

/**
 * 会话级轮次时序聚合的查询投影（非表映射）。
 *
 * <p>只承载 SQL 聚合出来的分子分母原值，比率由 {@code ChatTurnTimingStats} 统一派生 ——
 * 数据库里算浮点比率既不可移植，也会把口径埋进 SQL 里没人看得见。</p>
 */
@Data
public class ChatTurnTimingAggregatePO {

    /** 参与计时的轮次数（{@code model_round_count > 0}）。 */
    private Integer timedTurnCount;
    /** 模型墙钟累计（毫秒）。 */
    private Long modelMillis;
    /** 有首 token 采样的轮次数。 */
    private Integer ttftSampleCount;
    /** 首 token 延迟累计（毫秒）。 */
    private Long ttftMillisSum;
    /** 纯生成时长累计（毫秒）。 */
    private Long generationMillis;
    /** 输出 token 累计。 */
    private Long outputTokens;
    /** 输入 token 累计。 */
    private Long inputTokens;
    /** 缓存命中 token 累计。 */
    private Long cacheTokens;
}
