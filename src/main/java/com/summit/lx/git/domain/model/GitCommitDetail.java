package com.summit.lx.git.domain.model;

import java.util.List;

/**
 * 单次提交的详情：元信息与变更文件清单。
 *
 * @param sha         提交全量哈希
 * @param shortSha    提交短哈希
 * @param subject     提交标题
 * @param body        提交正文；没有正文时为空串
 * @param authorName  作者名
 * @param authorEmail 作者邮箱
 * @param committedAt 提交时间，git 直接输出的 ISO-8601 文本
 * @param parents     父提交哈希列表；根提交为空
 * @param files       变更文件清单
 */
public record GitCommitDetail(String sha, String shortSha, String subject, String body, String authorName,
                              String authorEmail, String committedAt, List<String> parents,
                              List<GitCommitFile> files) {
}
