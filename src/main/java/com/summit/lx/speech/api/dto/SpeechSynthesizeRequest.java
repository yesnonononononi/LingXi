package com.summit.lx.speech.api.dto;

/**
 * 朗读请求：待朗读的正文。
 *
 * @param text 正文纯文本（已由前端剥离 Markdown），空表示没有可朗读内容
 */
public record SpeechSynthesizeRequest(String text) {
}
