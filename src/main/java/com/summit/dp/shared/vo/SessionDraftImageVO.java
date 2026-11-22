package com.summit.dp.shared.vo;

/**
 * 草稿里挂的一张图片（出参）。
 *
 * @param id   图片标识
 * @param name 原始文件名，仅用于展示
 */
public record SessionDraftImageVO(String id, String name) {
}
