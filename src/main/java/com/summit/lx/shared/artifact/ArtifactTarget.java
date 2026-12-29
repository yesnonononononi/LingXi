package com.summit.lx.shared.artifact;

/**
 * 一个可下载制品的安装目标。
 *
 * @param targetId    落盘目录名，同时也是下载任务的唯一键
 * @param displayName 展示名，用于错误与忙提示文案
 * @param artifact    制品契约；清单条目缺失时为 null
 * @param sizeBytes   清单声明的期望字节数，未声明为 null
 */
public record ArtifactTarget(
        String targetId,
        String displayName,
        ArtifactSpec artifact,
        Long sizeBytes
) {

    /** 不可下载原因；可下载时返回 {@code null}。 */
    public String unavailableReason() {
        return artifact == null ? "清单缺少制品信息" : artifact.unavailableReason();
    }
}
