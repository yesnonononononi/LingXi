package com.summit.dp.model.api.dto;

/**
 * 提示词优化入参。模型由后端按设置里的旁路模型决定，请求不接受调用方指定。
 *
 * @param prompt 待优化的提示词原文
 */
public record PromptOptimizationRequest(String prompt) {
}
