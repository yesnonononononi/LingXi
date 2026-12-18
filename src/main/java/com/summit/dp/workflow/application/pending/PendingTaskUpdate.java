package com.summit.dp.workflow.application.pending;

import com.summit.dp.turn.domain.model.SubmitMode;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/**
 * 编辑一条待发送消息时提交的全部内容。
 *
 * <p>文本与附件是「补丁」语义：{@code input} 留空时若已有附件可清空正文，否则保留或校验；
 * {@code keepAttachmentIds} 为 {@code null} 表示既有附件不动，传入列表（含空/仅空白串）表示只保留列出的那些。</p>
 *
 * @param input             新正文；{@code null} 表示不修改
 * @param keepAttachmentIds 要保留的既有附件 id（统一覆盖图片与文档附件）；{@code null} 表示不动，空列表表示全部丢掉
 * @param images            这次新追加的图片
 * @param attachmentIds     这次新追加的会话附件 id（统一支持图片与文档/文本）
 * @param mode              本次发送意图（普通 / 计划 / 只读问答）
 * @param agentId           指定执行体；{@code null} 表示不指定
 *
 * <p>不带模型：本轮用哪个模型由服务端记录解析（所绑定 Agent 的模型或单例默认模型），
 * 排队期间不存模型快照 —— 否则用户改完默认模型、排队的消息还会跑在旧模型上。</p>
 */
public record PendingTaskUpdate(String input, List<String> keepAttachmentIds, List<MultipartFile> images,
                                List<String> attachmentIds,
                                SubmitMode mode, Long agentId) {

    /** 仅更新文本与既有/新增图片的编辑入口。 */
    public PendingTaskUpdate(String input, List<String> keepAttachmentIds, List<MultipartFile> images,
                             SubmitMode mode, Long agentId) {
        this(input, keepAttachmentIds, images, null, mode, agentId);
    }
}
