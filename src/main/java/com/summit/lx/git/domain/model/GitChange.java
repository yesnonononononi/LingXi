package com.summit.lx.git.domain.model;

/**
 * 一条工作区变更。
 *
 * @param path              相对仓库根的 POSIX 路径
 * @param originalPath      改名/复制前的路径，其余情形为 {@code null}
 * @param indexStatus       暂存区状态字符（{@code .} 表示未变，{@code ?} 表示未跟踪）
 * @param worktreeStatus    工作区状态字符
 * @param staged            是否已进入暂存区
 * @param unstaged          是否在工作区有未暂存改动
 * @param untracked         是否为未跟踪文件
 * @param conflicted        是否处于冲突状态
 * @param stagedAdditions   暂存区相对 HEAD 的新增行数
 * @param stagedDeletions   暂存区相对 HEAD 的删除行数
 * @param unstagedAdditions 工作区未暂存（含未跟踪文件或相对基线）的新增行数
 * @param unstagedDeletions 工作区未暂存（或相对基线）的删除行数
 * @param lastModifiedAt    工作区文件最后修改时间戳（毫秒）；文件已删除或超限降级时为 {@code null}
 */
public record GitChange(String path, String originalPath, String indexStatus, String worktreeStatus,
                        boolean staged, boolean unstaged, boolean untracked, boolean conflicted,
                        int stagedAdditions, int stagedDeletions,
                        int unstagedAdditions, int unstagedDeletions,
                        Long lastModifiedAt) {

    /** 仅含状态字段的构造，增删行数默认置 0、修改时间置 null（供纯 status 解析阶段使用）。 */
    public GitChange(String path, String originalPath, String indexStatus, String worktreeStatus,
                     boolean staged, boolean unstaged, boolean untracked, boolean conflicted) {
        this(path, originalPath, indexStatus, worktreeStatus, staged, unstaged, untracked, conflicted,
                0, 0, 0, 0, null);
    }

    /** 补充增删行统计与工作区最后修改时间，返回新的不可变条目。 */
    public GitChange withStats(int stagedAdd, int stagedDel, int unstagedAdd, int unstagedDel, Long modifiedAt) {
        return new GitChange(path, originalPath, indexStatus, worktreeStatus,
                staged, unstaged, untracked, conflicted,
                stagedAdd, stagedDel, unstagedAdd, unstagedDel, modifiedAt);
    }
}
