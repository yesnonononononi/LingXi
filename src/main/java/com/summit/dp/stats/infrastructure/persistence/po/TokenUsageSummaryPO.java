package com.summit.dp.stats.infrastructure.persistence.po;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.summit.dp.shared.persistence.handler.LargeTextTypeHandler;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * 单行快照（{@code token_usage_summary}）。
 *
 * <p>{@code payload} 显式挂 {@link LargeTextTypeHandler}：列是 CLOB，走默认的
 * {@code StringTypeHandler} 也能用 {@code getString} 读，但写侧行为依赖驱动实现，
 * 显式声明才能保证「列是 CLOB ⇒ 值按字符大对象落盘」这条不变量。</p>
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
    @TableField(typeHandler = LargeTextTypeHandler.class)
    private String payload;
    private Instant refreshedAt;
    private Instant createTime;
    private Instant updateTime;
}
