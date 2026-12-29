package com.summit.lx.git.application.vo;

import com.summit.lx.git.domain.model.GitWorktree;

import java.util.List;

/**
 * 工作树列表视图。
 *
 * @param items 工作树条目，主工作树在最前
 */
public record GitWorktreeListVO(List<GitWorktree> items) {
}
