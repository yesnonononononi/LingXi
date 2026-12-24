package com.summit.lx.ssh.domain.model;

/**
 * 远端后端部署的机器可读失败码：界面按它给处置，不解析自由文本。
 */
public enum RemoteDeployFailureCode {
    /** 主机 key 不在 known_hosts；首次信任由用户确认，部署不代劳。 */
    HOST_KEY_UNKNOWN,
    /** 主机 key 与 known_hosts 记录不一致。 */
    HOST_KEY_MISMATCH,
    /** 私钥不可用或认证被拒。 */
    SSH_AUTH_FAILED,
    /** 远端不是受支持的 Linux 平台。 */
    UNSUPPORTED_PLATFORM,
    /** 远端是 musl 且没有可用的系统 Java 21+，glibc 运行时镜像也上不去。 */
    UNSUPPORTED_LIBC,
    /** 远端没有 tar，解包无从谈起。 */
    MISSING_TAR,
    /** 本机安装包缺少后端产物（开发态直跑或产物目录损坏）。 */
    BUNDLE_UNAVAILABLE,
    /** 远端平台拿不到可用运行时：跨平台且远端没有 Java 21+。 */
    RUNTIME_UNAVAILABLE,
    /** Release 后端产物清单签名或包摘要校验失败（fail-closed，拒绝降级）。 */
    BUNDLE_VERIFY_FAILED,
    /** 从 Release 下载跨平台后端产物失败（网络错误或目标版本尚未发布）。 */
    BUNDLE_DOWNLOAD_FAILED,
    /** 上传或解包失败。 */
    UPLOAD_FAILED,
    /** 本机配置同步、备份或写入远端 config 目录失败。 */
    CONFIG_SYNC_FAILED,
    /** 后端进程起不来或立即退出。 */
    START_FAILED,
    /** 等了足够久仍未就绪。 */
    READY_TIMEOUT,
    /** 隧道建不起来。 */
    TUNNEL_FAILED,
    /** 远端后端身份读不到。 */
    IDENTITY_UNAVAILABLE,
    /** 远端后端的接入协议版本与客户端不兼容。 */
    PROTOCOL_INCOMPATIBLE,
    /** 目标配置了跳板机（ProxyJump），当前暂不支持经跳板机部署。 */
    PROXY_JUMP_UNSUPPORTED
}
