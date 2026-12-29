package com.summit.lx.git.application.command;

/**
 * 保存 stash 的请求。
 *
 * @param cwd              工作区目录
 * @param message          描述；为空时由 git 自动生成
 * @param includeUntracked 是否一并保存未跟踪文件
 */
public record GitStashPushCommand(String cwd, String message, boolean includeUntracked) {
}
