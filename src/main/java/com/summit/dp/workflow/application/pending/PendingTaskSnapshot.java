package com.summit.dp.workflow.application.pending;

import com.summit.dp.shared.vo.MessageAttachmentVO;

import java.util.List;

/**
 * 待发送队列快照（前端面板的数据源）。
 *
 * <p>只给统一附件元数据，不给图片字节：面板轮询时把 base64 塞进来会造成无谓序列化开销，
 * 图片缩略图与打开均按需加载。</p>
 */
public record PendingTaskSnapshot(boolean paused, String failure, List<Entry> entries) {

    /**
     * 一条待发送任务的展示视图。
     *
     * @param dispatching 本进程正在派发（内存标记，不落库）
     * @param attachments 统一附件元数据清单（按 kind 区分图片与文件，不含内容正文或模型指令）
     * @param status      PENDING / PAUSED / AWAITING_CONFIRM
     */
    public record Entry(String id, String input, boolean dispatching,
                        List<MessageAttachmentVO> attachments, String status) {

        public Entry {
            attachments = attachments == null ? List.of() : List.copyOf(attachments);
        }
    }
}
