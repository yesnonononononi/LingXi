package com.summit.lx.git.domain.model;

/**
 * 一条提交历史条目。
 *
 * @param sha          提交全量哈希
 * @param shortSha     提交短哈希
 * @param subject      提交标题
 * @param authorName   作者名
 * @param authorEmail  作者邮箱
 * @param committedAt  提交时间，git 直接输出的 ISO-8601 文本
 */
public record GitLogEntry(String sha, String shortSha, String subject, String authorName,
                          String authorEmail, String committedAt) {
}
