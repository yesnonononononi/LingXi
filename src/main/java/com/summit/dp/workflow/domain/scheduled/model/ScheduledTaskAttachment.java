package com.summit.dp.workflow.domain.scheduled.model;

/**
 * 定时任务持久化图片附件引用（存放于数据目录 {@code scheduled-attachments/<taskId>/} 下）。
 *
 * @param id      附件标识（内容哈希）
 * @param name    原始文件名
 * @param mime    图片 MIME 类型
 * @param size    字节大小
 * @param relPath 相对附件根目录的路径（{@code <taskId>/<id>.<ext>}）
 */
public record ScheduledTaskAttachment(
        String id,
        String name,
        String mime,
        long size,
        String relPath
) {
}
