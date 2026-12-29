package com.summit.lx.git.application.command;

/**
 * 创建工作树的请求。
 *
 * @param cwd          工作区目录
 * @param targetPath   新工作树的目录
 * @param branch       分支名
 * @param createBranch 是否新建分支；为假时检出已有分支
 * @param startPoint   新建分支的起点；为空时从 HEAD 起
 */
public record GitWorktreeAddCommand(String cwd, String targetPath, String branch, boolean createBranch,
                                    String startPoint) {
}
