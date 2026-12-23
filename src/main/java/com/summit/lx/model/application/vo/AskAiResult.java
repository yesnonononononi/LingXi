package com.summit.lx.model.application.vo;

/**
 * 「问 AI」一次问询的结果。
 *
 * @param conversationId 这段对话的标识；下一轮续聊与清除都以它为准
 * @param answer         本轮回答正文
 */
public record AskAiResult(String conversationId, String answer) {
}
