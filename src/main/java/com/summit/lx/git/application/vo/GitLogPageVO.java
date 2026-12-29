package com.summit.lx.git.application.vo;

import com.summit.lx.git.domain.model.GitLogEntry;

import java.util.List;

/**
 * 提交历史分页视图。
 *
 * @param items   本次返回的提交
 * @param hasMore 是否还有更早的提交
 */
public record GitLogPageVO(List<GitLogEntry> items, boolean hasMore) {
}
