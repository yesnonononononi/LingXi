package com.summit.lx.speech.application.vo;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.summit.lx.shared.config.PlainLongSerializer;
import com.summit.lx.speech.domain.model.SpeechCapability;
import com.summit.lx.speech.domain.model.SpeechModelManifest.InstallStatus;
import lombok.Builder;

import java.util.List;
import java.util.Map;

/**
 * 单条本地语音模型状态视图（覆盖识别与朗读两类能力）。
 */
@Builder
public record LocalSpeechModelVO(
        String id,
        String name,
        String description,
        String engineType,
        SpeechCapability capability,
        @JsonSerialize(using = PlainLongSerializer.class) Long sizeBytes,
        List<String> recommendedFor,
        Map<String, String> qualityByLang,
        InstallStatus status,
        int percent,
        @JsonSerialize(using = PlainLongSerializer.class) long downloadedBytes,
        @JsonSerialize(using = PlainLongSerializer.class) long totalBytes,
        @JsonSerialize(using = PlainLongSerializer.class) long diskBytes,
        String error,
        boolean downloadable,
        String unavailableReason
) {
}
