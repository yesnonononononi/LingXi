package com.summit.dp.shared.event;

import com.summit.dp.shared.model.TranscriptionMode;

/**
 * 语音识别配置变更事件：模式、本地模型或识别语言更新并落库后发布，
 * 供本地推理引擎在切换模式/模型/语言时优雅关闭不再匹配的常驻子进程。
 *
 * <p>位于 {@code shared.event} 避免 {@code user_configs} 模块反向依赖 {@code speech}。</p>
 *
 * @param mode         生效后的语音识别模式
 * @param localModelId 生效后的本地语音模型 ID；null 表示未选中
 * @param language     生效后的识别语言代码；null 表示自动检测
 */
public record TranscriptionConfigChangedEvent(TranscriptionMode mode, String localModelId, String language) {
}
