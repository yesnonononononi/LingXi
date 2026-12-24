package com.summit.lx.ssh.domain.model;

/**
 * 远端后端部署的阶段：失败归因落在具体阶段上，界面才能说清卡在哪一步。
 */
public enum RemoteDeployStage {
    /** 连上 SSH 并完成公钥认证。 */
    PROBE,
    /** 远端平台、libc、tar 与系统 Java 探测。 */
    PLATFORM_CHECK,
    /** 决定 app 层与 runtime 层从哪来、要不要传。 */
    BUNDLE_RESOLVE,
    /** 把 app / runtime / 清单经 stdin 管道送到远端并解包。 */
    UPLOAD,
    /** 按配置同步模式把本机受管配置写入远端 config 目录。 */
    SYNC_CONFIG,
    /** 在远端引导后端进程。 */
    START,
    /** 建立到远端回环端口的 SSH 本地转发。 */
    TUNNEL,
    /** 经隧道等 {@code /startup/ready} 返回 200。 */
    WAIT_READY,
    /** 取后端身份与一次性接入码。 */
    BOOTSTRAP
}
