package com.summit.lx.git.application.command;

import java.util.List;

/**
 * 针对若干路径的仓库操作请求（暂存、取消暂存）。
 *
 * @param cwd   工作区目录
 * @param paths 相对仓库根的路径列表；{@code all} 为真时忽略
 * @param all   是否作用于全部改动
 */
public record GitPathsCommand(String cwd, List<String> paths, boolean all) {
}
