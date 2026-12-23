package com.summit.lx.stats.domain.model;

import java.time.Instant;

/**
 * 账本行的维度快照：结算时从 {@code chat_turn} 与 {@code session} 抄下来。
 *
 * <p><b>为什么必须抄而不是读时反查</b>：账本与会话生命周期解耦（删会话不回退），
 * 会话被物理删除后 {@code chat_turn}、{@code session} 都没了 —— 反查只能得到空，
 * 历史用量分布会随着用户「不看旧会话」而缩水。</p>
 *
 * <p>{@code completedAt} 存 UTC 终态时刻：切天按业务时区在<b>读侧</b>做，
 * 结算时写死的 {@code stat_day} 只作为历史行的兜底。</p>
 *
 * @param completedAt   轮次终态 UTC 时间；历史行（回填不到）为 {@code null}
 * @param modelName     实际执行模型名；未知为 {@code null}
 * @param workspaceCwd  会话绑定目录（{@code session.cwd} 规范化绝对路径）；未绑定为 {@code null}
 * @param sessionSource 会话来源快照：{@code USER} / {@code SCHEDULED} / {@code SIDE}
 * @param subAgent      是否子代理轮次（{@code session.root_session_id <> 0}）
 */
public record TokenUsageDimensions(Instant completedAt,
                                   String modelName,
                                   String workspaceCwd,
                                   String sessionSource,
                                   boolean subAgent) {

    /** 会话来源：用户主动发起。 */
    public static final String SOURCE_USER = "USER";
    /** 会话来源：定时任务派生的审计会话（自动化口径）。 */
    public static final String SOURCE_SCHEDULED = "SCHEDULED";
    /** 会话来源：侧栏旁路会话（用户主动发起，算手动口径）。 */
    public static final String SOURCE_SIDE = "SIDE";

    public TokenUsageDimensions {
        modelName = blankToNull(modelName);
        workspaceCwd = blankToNull(workspaceCwd);
        sessionSource = sessionSource == null || sessionSource.isBlank()
                ? SOURCE_USER : sessionSource.trim().toUpperCase();
    }

    /** 回填不到的历史行：未绑定工作区、模型未知、来源按普通会话、非子代理。 */
    public static TokenUsageDimensions unknown() {
        return new TokenUsageDimensions(null, null, null, SOURCE_USER, false);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
