package com.summit.lx.cli.application.vo;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.summit.lx.cli.domain.model.NodeRuntimeManifest.InstallStatus;
import com.summit.lx.shared.config.PlainLongSerializer;
import lombok.Builder;

/**
 * lx CLI 前置 Node 依赖状态视图：宿主探测结果 + 已下载运行时的状态机快照。
 *
 * <p>{@code hostAvailable} 直接给出宿主 node 是否可充当 lx CLI 运行时（PATH 中存在且主版本达标），
 * 不可用时由 {@code hostReason} 说明原因；运行时是缺失时才需要下载的可选前置依赖。</p>
 */
@Builder
public record NodeRuntimeVO(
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
