package com.summit.lx.ssh.domain.model;

/**
 * 远端部署时的本机受管配置同步模式。
 */
public enum ConfigSyncMode {
    /** 跳过配置同步，保留空白远端实例。 */
    NONE,
    /** 仅当远端尚无任何受管配置文件时写入，避免二次部署覆盖远端改动。 */
    SEED_IF_EMPTY,
    /** 先在远端备份并保留其本机路径字段，再用本机受管配置覆盖并重启生效。 */
    OVERWRITE
}
