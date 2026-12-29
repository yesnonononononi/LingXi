package com.summit.lx.git.application.command;

/**
 * 创建提交的请求。
 *
 * @param cwd     工作区目录
 * @param message 提交信息
 * @param amend   是否改写上一次提交
 */
public record GitCommitCommand(String cwd, String message, boolean amend) {
}
