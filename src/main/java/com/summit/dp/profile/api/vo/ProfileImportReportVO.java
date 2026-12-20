package com.summit.dp.profile.api.vo;

import java.util.List;
import java.util.Map;

/**
 * 导入结果。
 *
 * @param formatVersion      包格式版本
 * @param applied            实际写入的配置文件与记录条数
 * @param clearedMachineLocal 被清空的机器相关字段标识（如 {@code settings.json:storage.dataDir}）
 * @param backupDir          导入前现有配置的备份目录，供用户回退
 */
public record ProfileImportReportVO(
        int formatVersion,
        Map<String, Integer> applied,
        List<String> clearedMachineLocal,
        String backupDir) {
}
