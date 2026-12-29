package com.summit.lx.git.application.command;

/**
 * 推送的请求。
 *
 * @param cwd          工作区目录
 * @param remote       远端名；为空时用当前分支的上游
 * @param branch       分支名；为空时用当前分支的上游
 * @param setUpstream  是否同时把推送目标设为上游
 */
public record GitPushCommand(String cwd, String remote, String branch, boolean setUpstream) {
}
