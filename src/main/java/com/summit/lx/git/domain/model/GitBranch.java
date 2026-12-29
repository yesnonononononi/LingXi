package com.summit.lx.git.domain.model;

/**
 * 一个分支条目。
 *
 * @param name     分支名；远端分支为 {@code origin/main} 形态
 * @param remote   是否远端分支
 * @param current  是否当前分支
 * @param headOid  分支头提交
 * @param upstream 上游分支；未设置时为 {@code null}
 * @param ahead    领先上游的提交数
 * @param behind   落后上游的提交数
 */
public record GitBranch(String name, boolean remote, boolean current, String headOid,
                        String upstream, int ahead, int behind) {
}
