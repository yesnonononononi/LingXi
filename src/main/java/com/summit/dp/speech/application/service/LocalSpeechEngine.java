package com.summit.dp.speech.application.service;

/**
 * 本地离线语音引擎抽象：统一承担识别（ASR）与朗读（TTS），屏蔽底层子进程与协议细节。
 */
public interface LocalSpeechEngine {

    /**
     * 使用指定已安装模型识别 16kHz 单声道 16-bit PCM WAV 音频。
     *
     * @param wavBytes WAV 文件原始字节
     * @param modelId  本地模型清单 ID
     * @param language 语言代码；null 表示自动检测
     * @return 识别文本（可能为空串）
     */
    String transcribe(byte[] wavBytes, String modelId, String language);

    /**
     * 使用指定已安装模型将正文合成为 WAV 音频。
     *
     * @param text    待朗读正文
     * @param modelId 本地模型清单 ID
     * @return WAV 文件原始字节
     */
    byte[] synthesize(String text, String modelId);

    /** 指定模型必备文件是否已完整落盘。 */
    boolean isModelInstalled(String modelId);

    /** 当前平台的预编译运行时必备文件是否已完整落盘。 */
    boolean isRuntimeInstalled();
}
