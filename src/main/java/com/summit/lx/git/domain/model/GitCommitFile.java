package com.summit.lx.git.domain.model;

/**
 * 提交涉及的一个文件。
 *
 * @param path      相对仓库根的 POSIX 路径
 * @param status    变更类型（{@code A}/{@code M}/{@code D}/{@code R} 等）
 * @param additions 新增行数；二进制文件为 {@code 0}
 * @param deletions 删除行数；二进制文件为 {@code 0}
 */
public record GitCommitFile(String path, String status, int additions, int deletions) {
}
