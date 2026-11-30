package com.summit.dp.instruction.infrastructure.persistence.po;

import lombok.Data;

import java.time.Instant;

/**
 * 度量查询的行载体（不是表映射）：预测行 + 该会话下一轮首条用户消息的原始载荷。
 *
 * <p>字段名与 SQL 别名一一对应（H2 会把别名大写，MyBatis 自动映射按大小写无关匹配）。</p>
 */
@Data
public class InstructionSamplePO {
    private Integer promptVersion;
    private Instant acceptedAt;
    private String prediction;
    /** 下一轮首条用户消息的 {@code session_message.content}（序列化后的实体 JSON）；无下文时为空。 */
    private String actualPayload;
}
