package com.summit.lx.git.domain.model;

/**
 * 一个工作树条目。
 *
 * @param path        工作树目录
 * @param head        其 HEAD 提交
 * @param branch      检出的分支；分离头指针时为 {@code null}
 * @param detached    是否处于分离头指针状态
 * @param bare        是否为裸仓库
 * @param isMain      是否为主工作树
 * @param locked      是否被锁定
 * @param lockReason  锁定原因
 * @param prunable    其目录是否已失效可清理
 * @param pruneReason 可清理原因
 */
public record GitWorktree(String path, String head, String branch, boolean detached, boolean bare,
                          boolean isMain, boolean locked, String lockReason, boolean prunable,
                          String pruneReason) {
}
