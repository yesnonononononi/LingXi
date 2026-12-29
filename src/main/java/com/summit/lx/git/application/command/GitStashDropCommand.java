package com.summit.lx.git.application.command;

/**
 * 删除 stash 记录的请求。
 *
 * @param cwd 工作区目录
 * @param ref stash 引用，形如 {@code stash@{0}}
 */
public record GitStashDropCommand(String cwd, String ref) {
}
