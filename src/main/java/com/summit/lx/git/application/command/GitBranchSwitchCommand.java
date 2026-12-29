package com.summit.lx.git.application.command;

/**
 * 切换或新建分支的请求。
 *
 * @param cwd        工作区目录
 * @param name       分支名
 * @param create     是否新建分支
 * @param startPoint 新建分支的起点；为空时从 HEAD 起
 */
public record GitBranchSwitchCommand(String cwd, String name, boolean create, String startPoint) {
}
