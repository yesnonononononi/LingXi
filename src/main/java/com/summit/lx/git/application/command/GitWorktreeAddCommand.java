package com.summit.lx.git.application.command;

/**
 * 创建工作树的请求。
 *
 * <p>落点目录由后端按 Git 设置的工作树根目录自动生成
 * （{@code <worktreePath>/<仓库目录名>/lx_<仓库目录名>_HHmm}），不由调用方指定。</p>
 *
 * @param cwd          工作区目录
 * @param branch       分支名
 * @param createBranch 是否新建分支；为假时检出已有分支
 * @param startPoint   新建分支的起点；为空时从 HEAD 起
 */
public record GitWorktreeAddCommand(String cwd, String branch, boolean createBranch, String startPoint) {
}
