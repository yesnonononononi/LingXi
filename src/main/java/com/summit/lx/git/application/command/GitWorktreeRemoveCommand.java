package com.summit.lx.git.application.command;

/**
 * 移除工作树的请求。
 *
 * @param cwd            工作区目录
 * @param targetPath     要移除的工作树目录
 * @param force          是否越过 git 的保护性拒绝（未提交改动、锁定）继续移除
 * @param deleteSessions 是否连同 cwd 指向该工作树的会话一并删除（用户确认后的选择）
 */
public record GitWorktreeRemoveCommand(String cwd, String targetPath, boolean force, boolean deleteSessions) {
}
