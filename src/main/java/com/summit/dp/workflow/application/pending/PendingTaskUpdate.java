package com.summit.dp.workflow.application.pending;

import com.summit.dp.turn.domain.model.SubmitMode;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/**
 * 编辑一条待发送消息时提交的全部内容。
 *
 * <p>文本与附件是「补丁」语义：{@code input} 留空表示只改别的，{@code keepAttachmentIds}
 * 为 {@code null} 表示附件不动。而 {@code mode} / {@code modelId} / {@code agentId}
 * 是「整笔覆盖」：编辑面板总能算出当前界面的选择，缺省当成「不改」只会让界面上显示的
 * 模型与实际派发的模型悄悄不一致。</p>
 *
 * @param input             新正文；空表示不修改
 * @param keepAttachmentIds 要保留的队列附件 id；{@code null} 表示不动，空列表表示全部丢掉
 * @param images            这次新追加的图片
 * @param attachmentIds     这次新追加的会话文档/文本附件 id；其正文在服务端提取后追加到正文末尾
 * @param mode              本次发送意图（普通 / 计划 / 只读问答）
 * @param modelId           指定模型；{@code null} 表示不指定（由 Agent 预设或会话默认决定）
 * @param agentId           指定执行体；{@code null} 表示不指定
 */
public record PendingTaskUpdate(String input, List<String> keepAttachmentIds, List<MultipartFile> images,
                                List<String> attachmentIds, SubmitMode mode, Long modelId, Long agentId) {

    /** 只有图片、没有新文档附件的常规编辑。 */
    public PendingTaskUpdate(String input, List<String> keepAttachmentIds, List<MultipartFile> images,
                             SubmitMode mode, Long modelId, Long agentId) {
        this(input, keepAttachmentIds, images, null, mode, modelId, agentId);
    }
}
