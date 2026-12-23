package com.summit.lx.stats.infrastructure.persistence.po;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/** 只增账本（{@code token_usage_ledger}）：一轮一行，删会话不动它。 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("token_usage_ledger")
public class TokenUsageLedgerPO {

    /** 轮次标识（{@code chat_turn.id}）：应用侧给值，不用自增。 */
    @TableId(type = IdType.INPUT)
    private Long turnId;
    private Long sessionId;
    private String statDay;
    private Long inputTokens;
    private Long outputTokens;
    private Long totalTokens;
    private Long cacheTokens;
    private Long reasoningTokens;
    private Long taskMillis;
    /** 轮次终态 UTC 时刻（{@code chat_turn.completed_at}）。 */
    private Instant completedAt;
    private String modelName;
    private String workspaceCwd;
    private String sessionSource;
    /** 是否子代理轮次；列名带 {@code is_} 前缀，故显式声明列映射。 */
    @TableField("is_sub_agent")
    private Boolean subAgent;
    private Instant createTime;
    private Instant updateTime;
}
