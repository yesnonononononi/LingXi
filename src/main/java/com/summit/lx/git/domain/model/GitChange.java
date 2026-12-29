package com.summit.lx.git.domain.model;

/**
 * 一条工作区变更。
 *
 * @param path           相对仓库根的 POSIX 路径
 * @param originalPath   改名/复制前的路径，其余情形为 {@code null}
 * @param indexStatus    暂存区状态字符（{@code .} 表示未变，{@code ?} 表示未跟踪）
 * @param worktreeStatus 工作区状态字符
 * @param staged         是否已进入暂存区
 * @param unstaged       是否在工作区有未暂存改动
 * @param untracked      是否为未跟踪文件
 * @param conflicted     是否处于冲突状态
 */
public record GitChange(String path, String originalPath, String indexStatus, String worktreeStatus,
                        boolean staged, boolean unstaged, boolean untracked, boolean conflicted) {
}
