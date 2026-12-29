package com.summit.lx.git.application.command;

/**
 * 只带工作区目录的请求（如清理失效工作树记录）。
 *
 * @param cwd 工作区目录
 */
public record GitCwdCommand(String cwd) {
}
