package com.summit.lx.git.application.command;

/**
 * 删除分支的请求。
 *
 * @param cwd   工作区目录
 * @param name  分支名
 * @param force 是否在分支尚未完全合并时强制删除（对应 {@code git branch -D}）
 */
public record GitBranchDeleteCommand(String cwd, String name, boolean force) {

    /** 兼容仅走安全删除（{@code -d}）的调用方。 */
    public GitBranchDeleteCommand(String cwd, String name) {
        this(cwd, name, false);
    }
}
