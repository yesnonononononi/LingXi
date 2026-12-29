package com.summit.lx.git.application.command;

/**
 * 应用 stash 的请求。
 *
 * @param cwd 工作区目录
 * @param ref stash 引用，形如 {@code stash@{0}}
 * @param pop 是否在应用后删除该记录
 */
public record GitStashApplyCommand(String cwd, String ref, boolean pop) {
}
