package com.summit.dp.session.application.service;

import com.summit.ddd.application.vo.Result;
import com.summit.dp.session.application.port.SessionAttachmentStore;
import com.summit.dp.session.application.port.SessionAttachmentStore.AttachmentContent;
import com.summit.dp.session.application.port.SessionAttachmentStore.StoredAttachment;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.utils.UploadRules;
import com.summit.dp.shared.vo.SessionAttachmentVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Optional;

/**
 * 会话文档/文本附件的上传与读取入口。
 *
 * <p>落盘即生成 32 位标识，只把标识与展示名回给前端；真实字节与路径解析完全留在后端。</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class SessionAttachmentService {

    private final SessionAttachmentStore attachments;
    private final SessionAggregateService sessions;

    /** 附件下载视图：包含展示名、MIME 与原始字节。 */
    public record AttachmentDownload(String name, String mime, byte[] data) {
    }

    /**
     * 上传一个文档或纯文本附件到会话附件目录。
     *
     * @param sessionId  会话 id
     * @param file       表单里的上传文件
     * @param sourcePath 工作区相对来源路径（可为空；后端归一后才写进附件元数据）
     * @return 上传回执（绝不含磁盘路径）
     */
    public Result<SessionAttachmentVO> upload(Long sessionId, MultipartFile file, @Nullable String sourcePath) {
        throwIf(sessionId == null, "会话ID不能为空");
        throwIf(file == null || file.isEmpty(), "请选择要上传的附件");
        sessions.requireOwned(sessionId);
        UploadRules.ensureDocumentSize(file.getSize());
        UploadRules.ResolvedAttachmentType resolved = UploadRules.requireSupportedDocument(
                file.getOriginalFilename(), file.getContentType());

        byte[] data;
        try {
            data = file.getBytes();
        } catch (IOException failure) {
            log.warn("读取上传附件失败: sessionId={}, name={}", sessionId, file.getOriginalFilename(), failure);
            throw new ClientException("读取上传附件失败");
        }
        StoredAttachment stored = attachments.store(sessionId, resolved, file.getOriginalFilename(), data, sourcePath);
        return Result.success(new SessionAttachmentVO(
                stored.id(), stored.name(), stored.size(), stored.mime(), stored.kind()));
    }

    /**
     * 读取会话附件原始字节（用于预览或下载）。
     *
     * @param sessionId    会话 id
     * @param attachmentId 附件标识
     * @return 附件内容；已发送清理或不存在时返回空（控制器回 404）
     */
    public Optional<AttachmentDownload> read(Long sessionId, String attachmentId) {
        throwIf(sessionId == null, "会话ID不能为空");
        sessions.requireOwned(sessionId);
        return attachments.readBytes(sessionId, attachmentId)
                .map(content -> new AttachmentDownload(content.meta().name(), content.meta().mime(), content.data()));
    }

    private static void throwIf(boolean condition, String errorMessage) {
        if (condition) {
            throw new ClientException(errorMessage);
        }
    }
}
