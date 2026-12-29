package com.summit.lx.git.application.command;

import java.util.List;

/**
 * 丢弃工作区改动的请求。
 *
 * @param cwd   工作区目录
 * @param paths 要丢弃的路径列表，必填
 * @param mode  {@code tracked} 还原已跟踪改动；{@code untracked} 删除未跟踪文件
 */
public record GitDiscardCommand(String cwd, List<String> paths, String mode) {
}
