package com.summit.lx.git.domain.model;

/**
 * 一条 stash 记录。
 *
 * @param ref     stash 引用，形如 {@code stash@{0}}
 * @param message stash 描述，git 未给描述时为 {@code null}
 * @param oid     stash 对应的提交哈希
 */
public record GitStash(String ref, String message, String oid) {
}
