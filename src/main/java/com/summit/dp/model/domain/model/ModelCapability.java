package com.summit.dp.model.domain.model;

import com.summit.core.model.DefaultModelProviderNames;
import com.summit.dp.shared.exception.ClientException;

/**
 * 一条模型行为哪一种请求服务。
 *
 * <p>模型行的身份是「提供商 + 模型名 + 用途」：同一个模型名下对话、语音合成、语音转写是三条独立记录，
 * 因为它们的请求地址不同。用途是唯一判据，交给框架的 provider 名由它推导，不单独设定。</p>
 */
public enum ModelCapability {
    /** 对话、工具调用与旁路压缩。 */
    CHAT(null),
    /** 生图。 */
    IMAGE(DefaultModelProviderNames.DEFAULT_IMAGE),
    /** 朗读：请求语音合成端点。 */
    AUDIO_SPEECH(DefaultModelProviderNames.DEFAULT_AUDIO),
    /** 语音输入：请求语音转写端点。 */
    AUDIO_TRANSCRIPTION(DefaultModelProviderNames.DEFAULT_AUDIO);

    private final String frameworkProvider;

    ModelCapability(String frameworkProvider) {
        this.frameworkProvider = frameworkProvider;
    }

    /** 交给框架的 provider 名；{@code null} 表示走框架默认对话模型。 */
    public String frameworkProvider() {
        return frameworkProvider;
    }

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
     * 由交给框架的 provider 名反查用途：媒体通道一个名字对应一类能力，其余则属于文本模型。
     *
     * <p>两处需要它：旧数据只有 provider 名时回填用途；判断一条已装配好的运行时配置是不是文本模型。
     * 语音当时合成与转写共用一个 provider，无法区分，按朗读归位 —— 读错方向只影响个别记录，
     * 与「全部当成文本模型」相比不会让语音行落进对话模型的可选范围。</p>
     */
    public static ModelCapability ofFrameworkProvider(String provider) {
        if (DefaultModelProviderNames.DEFAULT_IMAGE.equals(provider)) {
            return IMAGE;
        }
        if (DefaultModelProviderNames.DEFAULT_AUDIO.equals(provider)) {
            return AUDIO_SPEECH;
        }
        return CHAT;
    }
}
