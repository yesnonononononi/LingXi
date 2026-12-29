package com.summit.lx.git.application.vo;

import com.summit.lx.git.domain.model.GitBranch;

import java.util.List;

/**
 * 分支列表视图。
 *
 * @param current 当前分支名；分离头指针时为 {@code null}
 * @param items   分支条目
 */
public record GitBranchListVO(String current, List<GitBranch> items) {
}
