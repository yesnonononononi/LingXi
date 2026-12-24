package com.summit.lx.ssh.domain.model;

import java.util.List;
import java.util.Map;

/**
 * 一次远端部署的配置同步结果。
 *
 * @param status        同步结论
 * @param syncedCounts  实际写入远端的各受管配置文件记录数
 * @param clearedFields 同步过程中剥离的本机专属字段标识
 * @param backupPath    覆盖前创建的远端备份目录；未执行备份时为 {@code null}
 */
public record ConfigSyncReport(Status status, Map<String, Integer> syncedCounts,
                               List<String> clearedFields, String backupPath) {

    /** 配置同步状态。 */
    public enum Status {
        /** 调用方显式关闭配置同步。 */
        SKIPPED_DISABLED,
        /** 远端已存在受管配置，且模式为 {@link ConfigSyncMode#SEED_IF_EMPTY}。 */
        SKIPPED_EXISTING,
        /** 本机尚无任何可同步的受管配置。 */
        SKIPPED_EMPTY_LOCAL,
        /** 首次部署已将本机配置写入远端。 */
        SYNCED,
        /** 已备份远端现有配置并完成覆盖写入。 */
        OVERWRITTEN
    }
}
