package com.summit.lx.speech.application.vo;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.summit.lx.shared.artifact.InstallStatus;
import com.summit.lx.shared.config.PlainLongSerializer;
import lombok.Builder;

/**
 * 本地推理运行时状态视图。
 */
@Builder
public record LocalSpeechRuntimeVO(
        String version,
        String platform,
        InstallStatus status,
        int percent,
        @JsonSerialize(using = PlainLongSerializer.class) long downloadedBytes,
        @JsonSerialize(using = PlainLongSerializer.class) long totalBytes,
        @JsonSerialize(using = PlainLongSerializer.class) long diskBytes,
        @JsonSerialize(using = PlainLongSerializer.class) Long expectedSizeBytes,
        boolean downloadable,
        String unavailableReason,
        String error
) {
}
