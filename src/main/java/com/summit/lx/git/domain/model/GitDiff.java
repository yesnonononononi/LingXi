package com.summit.lx.git.domain.model;

/**
 * 单个文件的差异。
 *
 * @param path       相对仓库根的 POSIX 路径
 * @param scope      {@code unstaged} / {@code staged} / {@code all}
 * @param binary     是否为二进制内容（此时不给文本差异）
 * @param truncated  差异是否因超出上限被截断
 * @param additions  新增行数
 * @param deletions  删除行数
 * @param patch      补丁文本；二进制或截断到无内容时为 {@code null}
 */
public record GitDiff(String path, String scope, boolean binary, boolean truncated,
                      int additions, int deletions, String patch) {
}
