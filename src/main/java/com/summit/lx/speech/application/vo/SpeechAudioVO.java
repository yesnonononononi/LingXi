package com.summit.lx.speech.application.vo;

/**
 * 一次朗读的产物：内联音频与它的 MIME。
 *
 * <p>返回 base64 而不是文件地址：朗读是一次性的短音频，落盘只会留下一堆没人清理的文件；
 * 前端拿到后直接交给 {@code Audio} 播放。</p>
 *
 * @param base64Data 音频字节的 base64
 * @param mimeType   音频 MIME（由请求的容器格式决定，缺省 audio/mpeg）
 */
public record SpeechAudioVO(String base64Data, String mimeType) {
}
