package com.summit.dp.speech.application.service;

/**
 * 本地离线语音识别引擎抽象：屏蔽底层子进程管理与协议细节。
 */
public interface LocalTranscriptionEngine {

    /** 运行中的常驻子进程状态。 */
    record WorkerStatus(boolean running, String modelId) {
        public static final WorkerStatus IDLE = new WorkerStatus(false, null);
    }

    /**
     * 使用指定已安装模型识别 16kHz 单声道 16-bit PCM WAV 音频。
     *
     * @param wavBytes WAV 文件原始字节
     * @param modelId  本地模型清单 ID
     * @param language 语言代码；null 表示自动检测
     * @return 识别文本（可能为空串）
     */
    String transcribe(byte[] wavBytes, String modelId, String language);

    /** 指定模型必备文件是否已完整落盘。 */
    boolean isModelInstalled(String modelId);

    /** 当前平台的预编译运行时必备文件是否已完整落盘。 */
    boolean isRuntimeInstalled();

    /** 优雅关闭当前常驻工作进程（无进程时无操作）。 */
    void stopWorker();

    /** 若当前常驻工作进程正加载指定模型，则优雅关闭并等待退出。 */
    void stopIfModel(String modelId);

    /** 当前常驻工作进程状态快照。 */
    WorkerStatus workerStatus();
}
