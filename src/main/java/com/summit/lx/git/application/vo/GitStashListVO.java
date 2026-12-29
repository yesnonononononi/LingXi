package com.summit.lx.git.application.vo;

import com.summit.lx.git.domain.model.GitStash;

import java.util.List;

/**
 * stash 列表视图。
 *
 * @param items stash 条目，最新的在最前
 */
public record GitStashListVO(List<GitStash> items) {
}
