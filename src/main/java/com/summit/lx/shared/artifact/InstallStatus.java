package com.summit.lx.shared.artifact;

/**
 * 可下载制品（运行时、模型等）的安装状态。
 *
 * <p>状态完全由「磁盘实物 + 内存下载任务」推导，不落库。前端按常量名消费，
 * 改动常量名等于破坏契约。</p>
 */
public enum InstallStatus {
    NOT_INSTALLED,
    DOWNLOADING,
    INSTALLED,
    FAILED
}
