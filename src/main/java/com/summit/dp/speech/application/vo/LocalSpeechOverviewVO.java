package com.summit.dp.speech.application.vo;

import java.util.List;

/**
 * 本地语音模型总览视图：当前配置 + 运行时状态 + 模型清单与实时安装状态。
 */
public record LocalSpeechOverviewVO(
        String mode,
        String localModelId,
        String language,
        String platform,
        LocalSpeechRuntimeVO runtime,
        List<LocalSpeechModelVO> models
) {
}
