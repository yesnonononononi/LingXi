package com.summit.lx.git.application.command;

/**
 * 扫描工作树关联会话的请求。
 *
 * @param cwd        工作区目录（用于定位仓库）
 * @param targetPath 工作树目录
 */
public record GitWorktreeSessionsQuery(String cwd, String targetPath) {
}
