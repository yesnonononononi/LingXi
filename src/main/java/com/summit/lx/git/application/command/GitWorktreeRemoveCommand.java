package com.summit.lx.git.application.command;

/**
 * 移除工作树的请求。
 *
 * @param cwd        工作区目录
 * @param targetPath 要移除的工作树目录
 * @param force      是否在存在未提交改动时强制移除
 */
public record GitWorktreeRemoveCommand(String cwd, String targetPath, boolean force) {
}
