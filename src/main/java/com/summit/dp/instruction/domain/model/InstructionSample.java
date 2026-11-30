package com.summit.dp.instruction.domain.model;

import java.time.Instant;

/**
 * 一条用于度量预测质量的样本。
 *
 * <p>{@code actualPayload} 是该会话**下一轮**首条用户消息的原始载荷（序列化后的
 * {@code UserMessageEntity}），解析交给应用层 —— 仓储只负责取数，不认识消息体格式。</p>
 *
 * <p>只保留度量需要的四个事实：口径版本、是否被采纳、预测正文、真实下文。</p>
 */
public record InstructionSample(int promptVersion, Instant acceptedAt, String prediction, String actualPayload) {
}
