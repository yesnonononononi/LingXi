package com.summit.lx.git.domain.model;

/**
 * 一次远端同步操作的结果。
 *
 * @param remote 实际使用的远端名；未指定时为 {@code null}
 * @param branch 实际使用的分支名；未指定时为 {@code null}
 * @param output git 的原始输出，供界面提示
 */
public record GitSyncResult(String remote, String branch, String output) {
}
