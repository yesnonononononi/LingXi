package com.summit.dp.shared.vo;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.summit.dp.shared.config.PlainLongSerializer;
import lombok.Builder;
import lombok.Data;

/**
 * 会话级模型时序与用量汇总（随 {@link SessionTokenAuditVO} 一起下发）。
 *
 * <p><b>挂在 token 审计里而不是另开端点</b>：侧边栏的「统计」与「上下文构成」是同一次打开、
 * 同一次刷新，分成两个接口会让两块数字不同步；复用现有
 * {@code GET /session/{id}/token-audit} 与 {@code token_audit_snapshot} 推送即可。</p>
 *
 * <p><b>比率全部由后端算好</b>：会话级 TPS 必须是 Σ输出 / Σ生成时长，不能把每轮 TPS 再平均；
 * 前端只显示、不重算，避免两边口径漂移。</p>
 *
 * <p><b>类型约定与 {@link SessionTokenAuditVO} 相同</b>：token 计数用 {@link Integer}，
 * 只有 ID 才用 {@link Long}（会被全局序列化成字符串）。毫秒累计值可能超过 int 上限的极端情况，
 * 用 {@link Long} 但显式套 {@link PlainLongSerializer} 保持数值 JSON —— 否则前端按 number
 * 解析会拿到字符串整行不渲染。</p>
 */
@Data
@Builder
public class SessionTimingStatsVO {

    /** 参与计时的轮次数（跑过模型的轮次）。 */
    private Integer timedTurnCount;
    /** 模型用时累计（毫秒）：各 loop round 墙钟之和。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonSerialize(using = PlainLongSerializer.class)
    private Long modelMillis;
    /** 平均首 token 延迟（毫秒）；无样本为 null，绝不显示成 0。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Integer avgFirstTokenMillis;
    /** 加权输出速度（tokens/秒）= Σ输出 / Σ生成时长；样本不足为 null。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Double tokensPerSecond;
    /** 缓存命中率 = Σ缓存 / Σ输入；无输入样本为 null。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Double cacheHitRatio;
    /** 输出 token 累计（AI 回复产出）。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Integer outputTokens;
    /** 工具调用条数（本会话自身轮次产生的卡片数）。 */
    private Integer toolCallCount;
}
