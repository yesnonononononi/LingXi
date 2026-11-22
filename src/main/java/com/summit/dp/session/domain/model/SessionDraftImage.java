package com.summit.dp.session.domain.model;

/**
 * 草稿里挂的一张图片。
 *
 * <p>只记标识与文件名，不记字节：图片本体按内容哈希落在图片缓存目录里，
 * 草稿文件重写一次就把图片复制一份会让磁盘按「每次输入」增长。</p>
 *
 * @param id   图片标识（前端侧引用，原样回传）
 * @param name 原始文件名，仅用于展示
 */
public record SessionDraftImage(String id, String name) {
}
