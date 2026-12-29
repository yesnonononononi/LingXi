package com.summit.lx.git.application.command;

/**
 * 拉取远端引用的请求。
 *
 * @param cwd    工作区目录
 * @param remote 远端名；为空时用当前分支的上游
 * @param prune  是否清理远端已删除的引用
 */
public record GitFetchCommand(String cwd, String remote, boolean prune) {
}
