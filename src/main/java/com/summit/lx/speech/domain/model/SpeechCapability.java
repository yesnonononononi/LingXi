package com.summit.lx.speech.domain.model;

/**
 * 本地语音模型的能力类型：用于在同一份 {@code speech-models.json} 清单中区分识别与朗读模型。
 */
public enum SpeechCapability {
    /** 语音识别（ASR）。 */
    ASR,
    /** 语音合成/朗读（TTS）。 */
    TTS
}
