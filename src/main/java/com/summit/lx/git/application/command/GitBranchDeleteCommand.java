package com.summit.lx.git.application.command;

/**
 * 删除分支的请求。
 *
 * @param cwd  工作区目录
 * @param name 分支名
 */
public record GitBranchDeleteCommand(String cwd, String name) {
}
