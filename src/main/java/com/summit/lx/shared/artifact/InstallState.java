package com.summit.lx.shared.artifact;

/**
 * 单个制品的安装状态快照。
 *
 * @param status          当前安装状态
 * @param percent         下载进度（0-99；已安装恒为 100）
 * @param downloadedBytes 已下载字节数
 * @param totalBytes      预计总字节数，未知为 0
 * @param diskBytes       已安装占盘字节数，未安装为 0
 * @param error           失败原因，仅 {@link InstallStatus#FAILED} 有值
 */
public record InstallState(
        InstallStatus status,
        int percent,
        long downloadedBytes,
        long totalBytes,
        long diskBytes,
        String error
) {
}
