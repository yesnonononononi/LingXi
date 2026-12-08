package com.summit.dp.shared.vo;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.summit.dp.session.domain.model.MessageAttachment;
import com.summit.dp.shared.utils.UploadRules;
import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * 用户消息 / 待发送队列附件对外展示契约（统一覆盖图片与文件附件）。
 *
 * @param id        会话附件标识（32 位十六进制）
 * @param name      原始文件名
 * @param extension 规范化小写扩展名（不含点号）
 * @param kind      附件大类（{@code image} / {@code document} / {@code text}）
 * @param mime      标准 MIME 类型
 * @param sizeBytes 文件字节大小
 * @param pageCount 总页数（仅分页文档如 PDF 有值，其余为 {@code null}）
 */
public record MessageAttachmentVO(
        @JsonProperty("id") String id,
        @JsonProperty("name") String name,
        @JsonProperty("extension") String extension,
        @JsonProperty("kind") String kind,
        @JsonProperty("mime") String mime,
        @JsonProperty("sizeBytes") long sizeBytes,
        @JsonProperty("pageCount") @Nullable Integer pageCount
) {

    /** 从领域附件元数据转为展示 VO。 */
    public static MessageAttachmentVO from(MessageAttachment attachment) {
        return new MessageAttachmentVO(
                attachment.id(),
                attachment.name(),
                attachment.extension(),
                attachment.kind(),
                attachment.mime(),
                attachment.sizeBytes(),
                attachment.pageCount()
        );
    }

    /** 批量转换为不可变 VO 列表。 */
    public static List<MessageAttachmentVO> fromList(@Nullable List<MessageAttachment> attachments) {
        if (attachments == null || attachments.isEmpty()) {
            return List.of();
        }
        return attachments.stream().map(MessageAttachmentVO::from).toList();
    }

    /** 是否为图片附件。 */
    @JsonIgnore
    public boolean isImage() {
        return UploadRules.AttachmentKind.IMAGE.code().equals(kind);
    }
}
