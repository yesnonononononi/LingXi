package com.summit.dp.model.api.dto;

/**
 * 「问 AI」清除当前对话上下文的请求。
 *
 * @param conversationId 要清除的对话标识
 */
public record AskAiClearRequest(String conversationId) {
}
