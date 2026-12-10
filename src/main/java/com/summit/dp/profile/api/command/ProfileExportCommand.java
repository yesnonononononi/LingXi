package com.summit.dp.profile.api.command;

/**
 * 导出请求。
 *
 * @param password 口令：用于加密配置包，至少 12 位
 */
public record ProfileExportCommand(String password) {
}
