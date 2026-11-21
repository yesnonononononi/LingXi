package com.summit.dp.goal.infrastructure.persistence.po;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.Instant;

/**
 * 会话目标表。
 *
 * <p>可空列一律 {@code FieldStrategy.ALWAYS}：达成后要把 {@code last_gap} 清成 NULL，
 * 默认策略会跳过 null 字段，旧失败原因就永远留在库里继续被注入。</p>
 */
@Data
@TableName("session_goal")
public class SessionGoalPO {

    @TableId(type = IdType.INPUT)
    private Long id;
    private Long sessionId;
    private String goalText;
    private String acceptKind;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String acceptCommand;
    private String status;
    private Integer goalRounds;
    private Integer stallCount;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String lastGap;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String lastGapFingerprint;
    private Instant createAt;
    private Instant updateAt;
}
