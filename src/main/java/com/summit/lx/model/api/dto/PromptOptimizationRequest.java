package com.summit.lx.model.api.dto;

/**
 * 提示词优化入参。模型由后端按设置里的旁路模型决定，请求不接受调用方指定。
 *
 * @param prompt    待优化的提示词原文
 * @param sessionId 当前会话标识（可选）；用于渲染旁路模型的动态请求头
 */
public record PromptOptimizationRequest(String prompt, String sessionId) {
}
