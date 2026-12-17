package com.summit.dp.workflow.infrastructure.review;

/**
 * 一次执行提炼出的审查输入：独占 {@code execution_finish} 批次的正文，以及过程回放与工作产物摘要。
 *
 * @param actualOutput    最终交付正文（独占调用 {@code execution_finish} 批次的 AI 正文）
 * @param evidenceSummary 供只读裁判消费的 {@code [过程回放]} 与 {@code [工作产物]} 文本
 */
public record ReviewEvidence(String actualOutput, String evidenceSummary) {
}
