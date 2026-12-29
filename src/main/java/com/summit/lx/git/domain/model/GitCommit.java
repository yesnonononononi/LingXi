package com.summit.lx.git.domain.model;

/**
 * 一次提交的结果。
 *
 * @param sha      提交全量哈希
 * @param shortSha 提交短哈希
 * @param summary  提交标题
 * @param branch   提交所在分支；分离头指针时为 {@code null}
 */
public record GitCommit(String sha, String shortSha, String summary, String branch) {
}
