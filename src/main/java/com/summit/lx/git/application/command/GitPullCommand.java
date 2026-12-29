package com.summit.lx.git.application.command;

/**
 * 拉取并快进的请求。
 *
 * @param cwd    工作区目录
 * @param remote 远端名；为空时用当前分支的上游
 * @param branch 分支名；为空时用当前分支的上游
 */
public record GitPullCommand(String cwd, String remote, String branch) {
}
