package com.summit.dp.shared.vo;

/**
 * 会话文档/文本附件上传回执（出参）。
 *
 * <p>只返回无意义标识与展示元数据，绝不返回服务端磁盘路径。</p>
 *
 * @param id   附件标识（32 位十六进制）
 * @param name 原始文件名，仅用于展示与卡片标题
 * @param size 文件字节数
 * @param mime 归一后的 MIME 类型
 * @param kind 附件类别（{@code document} / {@code text}）
 */
public record SessionAttachmentVO(String id, String name, long size, String mime, String kind) {
}
