package com.summit.dp.model.domain.model;

import com.summit.dp.shared.exception.ClientException;

/**
 * 一条模型为哪一种请求服务。
 *
 * <p>模型行的身份是「提供商 + 模型名 + 用途」：同一个模型名下对话、语音合成、语音转写是三条独立记录，
 * 因为它们的请求地址不同。用途只在这里定义，框架侧按线路协议另有一份口径，两者不再互相推导。</p>
 */
public enum ModelCapability {
    /** 对话、工具调用与旁路压缩。 */
    CHAT,
    /** 生图。 */
    IMAGE,
    /** 朗读：请求语音合成端点。 */
    AUDIO_SPEECH,
    /** 语音输入：请求语音转写端点。 */
    AUDIO_TRANSCRIPTION;

    /**
     * 旧记录里 {@code provider} 列存过的两个媒体标记。
     *
     * <p>只用于给没有用途字段的历史行回填用途，不参与任何路由：框架侧已按线路协议选实现，
     * 这两个字符串不会再被发给框架。</p>
     */
    private static final String LEGACY_IMAGE = "default-image-model";
    private static final String LEGACY_AUDIO = "default-audio-model";

    public boolean isAudio() {
        return this == AUDIO_SPEECH || this == AUDIO_TRANSCRIPTION;
    }

    /** 解析请求里的用途标识；空表示未指定，未知值直接拒绝。 */
    public static ModelCapability parse(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String normalized = value.trim();
        for (ModelCapability capability : values()) {
            if (capability.name().equalsIgnoreCase(normalized)) {
                return capability;
            }
        }
        throw new ClientException("未知的接口用途: " + value);
    }

    /**
     * 由旧记录的 {@code provider} 列回填用途，其余一律按文本模型。
     *
     * <p>语音当时合成与转写共用一个标记，无法区分，按朗读归位 —— 读错方向只影响个别记录，
     * 与「全部当成文本模型」相比不会让语音行落进对话模型的可选范围。</p>
     */
    public static ModelCapability ofLegacyProvider(String provider) {
        if (LEGACY_IMAGE.equals(provider)) {
            return IMAGE;
        }
        if (LEGACY_AUDIO.equals(provider)) {
            return AUDIO_SPEECH;
        }
        return CHAT;
    }
}
