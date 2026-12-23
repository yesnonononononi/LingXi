package com.summit.lx.stats.infrastructure.persistence.po;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * 单行结算状态（{@code token_usage_summary}）。
 *
 * <p>{@code payload} 列在 V69 之后不再写入（原 JSON 快照已退场，累计读数由账本聚合），
 * 因此这里没有对应字段；列本身被脚本门禁禁 DROP，留在库里作历史遗迹。</p>
 *
 * <p>{@code cleared_at}（V71）是账本清空水位：置位后对账只结算晚于它的轮次。</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("token_usage_summary")
public class TokenUsageSummaryPO {

    /** 单行表固定主键 1。 */
    @TableId(type = IdType.INPUT)
    private Long id;
    private Long version;
    private Instant refreshedAt;
    private String lastAlertDay;
    private Long lastAlertThreshold;
    /** 账本清空水位（UTC 终态时刻）；空表示从未清空过。 */
    private Instant clearedAt;
    private Instant createTime;
    private Instant updateTime;
}
