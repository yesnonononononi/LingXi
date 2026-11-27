package com.summit.dp.workflow.application.scheduled;

import com.summit.dp.workflow.domain.scheduled.model.ScheduledTaskAttachment;

import java.util.Optional;

/**
 * 定时任务图片附件存储端口：按任务生命周期持久化在数据目录中，
 * 支持重复触发多次读取以及随任务删除清理。
 */
public interface ScheduledTaskAttachmentStore {

    long MAX_ATTACHMENT_BYTES = 10L * 1024 * 1024;

    ScheduledTaskAttachment store(long taskId, String fileName, String mime, byte[] data);

    byte[] read(ScheduledTaskAttachment attachment);

    Optional<byte[]> readOptional(ScheduledTaskAttachment attachment);

    void deleteAttachment(long taskId, String attachmentId);

    void deleteTask(long taskId);
}
