package com.summit.dp.session.domain.model;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.summit.dp.session.application.port.SessionAttachmentStore;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.utils.UploadRules;
import org.jspecify.annotations.Nullable;

import java.util.Locale;

/**
 * 消息与待发送任务携带的会话附件元数据（统一承载图片、文档与纯文本引用，不含面向模型的提示词文案）。
 *
 * @param id        会话附件标识（32 位十六进制）
 * @param name      原始文件名
 * @param extension 规范化小写扩展名（不含点号，如 {@code png} / {@code pdf} / {@code docx}）
 * @param kind      附件大类（{@code image} / {@code document} / {@code text}）
 * @param mime      标准 MIME 类型
 * @param sizeBytes 文件字节大小
 * @param pageCount 总页数（仅分页文档如 PDF 有值，其余为 {@code null}）
 */
public record MessageAttachment(
        String id,
        String name,
        String extension,
        String kind,
        String mime,
        long sizeBytes,
        @Nullable Integer pageCount
) {

    @JsonCreator
    public MessageAttachment {
        if (id == null || id.isBlank()) {
            throw new ClientException("附件标识不能为空");
        }
        extension = extension == null ? "" : extension.trim().toLowerCase(Locale.ROOT);
        mime = normalizeMime(mime, extension);
        kind = normalizeKind(kind, mime, extension);
        name = (name == null || name.isBlank()) ? id : name;
        sizeBytes = Math.max(sizeBytes, 0L);
        pageCount = (pageCount != null && pageCount > 0) ? pageCount : null;
    }

    /** 构造文档/文本附件元数据的简洁入口（按扩展名自动归一类别与 MIME）。 */
    public MessageAttachment(String id, String name, String extension, long sizeBytes, @Nullable Integer pageCount) {
        this(id, name, extension, null, null, sizeBytes, pageCount);
    }

    /** 是否为图片附件。 */
    @JsonIgnore
    public boolean isImage() {
        return UploadRules.AttachmentKind.IMAGE.code().equals(kind);
    }

    /** 从会话附件存储记录构造消息附件引用。 */
    public static MessageAttachment fromStored(SessionAttachmentStore.StoredAttachment stored,
                                               @Nullable Integer pageCount) {
        return new MessageAttachment(
                stored.id(),
                stored.name(),
                stored.extension(),
                stored.kind(),
                stored.mime(),
                stored.size(),
                pageCount
        );
    }

    private static String normalizeMime(@Nullable String rawMime, String extension) {
        if (rawMime != null && !rawMime.isBlank()) {
            return rawMime.trim().toLowerCase(Locale.ROOT);
        }
        String imageMime = UploadRules.imageMimeByExtension(extension);
        if (imageMime != null) {
            return imageMime;
        }
        String docMime = UploadRules.documentMimeByExtension(extension);
        return docMime != null ? docMime : "application/octet-stream";
    }

    private static String normalizeKind(@Nullable String rawKind, String mime, String extension) {
        if (rawKind != null && !rawKind.isBlank()) {
            return rawKind.trim().toLowerCase(Locale.ROOT);
        }
        if (mime.startsWith("image/") || UploadRules.imageMimeByExtension(extension) != null) {
            return UploadRules.AttachmentKind.IMAGE.code();
        }
        UploadRules.AttachmentKind docKind = UploadRules.documentKindByExtension(extension);
        return docKind != null ? docKind.code() : UploadRules.AttachmentKind.DOCUMENT.code();
    }
}
