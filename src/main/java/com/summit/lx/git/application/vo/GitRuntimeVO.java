package com.summit.lx.git.application.vo;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.summit.lx.shared.artifact.InstallStatus;
import com.summit.lx.shared.config.PlainLongSerializer;
import lombok.Builder;

/**
 * Git 运行时套件状态视图：宿主探测结果 + 已下载运行时的状态机快照。
 *
 * <p>{@code hostAvailable} 给出宿主机自带的 git 是否可直接承担版本控制（PATH 中存在且版本达标），
 * 不可用时由 {@code hostReason} 说明原因；套件只在宿主不可用时才需要下载。</p>
 */
@Builder
public record GitRuntimeVO(
        String version,
        String platform,
        boolean hostAvailable,
        String hostVersion,
        String hostReason,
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
