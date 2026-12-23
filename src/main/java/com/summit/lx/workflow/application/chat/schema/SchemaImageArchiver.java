package com.summit.lx.workflow.application.chat.schema;

import com.summit.lx.session.application.port.SessionAttachmentStore;
import com.summit.lx.session.application.port.SessionAttachmentStore.AttachmentContent;
import com.summit.lx.session.application.port.SessionAttachmentStore.StoredAttachment;
import com.summit.lx.session.application.port.SessionDraftImageStore;
import com.summit.lx.session.application.port.SessionDraftImageStore.DraftImageContent;
import com.summit.lx.session.application.port.SessionDraftImageStore.DraftStoredImage;
import com.summit.lx.session.domain.model.ChatInputSchema;
import com.summit.lx.session.domain.model.ImageReviewSchema;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.utils.UploadRules;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 输入 Schema 里的图片引用归档器：把草稿图的 {@code draftImageId} 落成会话持久附件的
 * {@code attachmentId}。
 *
 * <p><b>为什么必须归档</b>：草稿目录在提交后整体清理（入队与受理都会删），只留草稿标识的
 * Schema 一旦落库，派发或重发时就再也读不到原图。归档后的 {@code attachmentId} 同时服务
 * 模型组装、历史回放与重发。</p>
 *
 * <p><b>图片不进普通附件</b>：这里只写会话附件目录并返回引用，绝不触碰
 * {@code SessionMessage.attachments}，否则气泡里会重复渲染一份普通图片缩略图。</p>
 */
@Component
@RequiredArgsConstructor
public class SchemaImageArchiver {

    /** 图片读不到时的统一拒绝文案：草稿图与已归档附件共用同一句话。 */
    private static final String EXPIRED_IMAGE = "图片已失效，请重新上传";

    private final SessionAttachmentStore sessionAttachments;
    private final SessionDraftImageStore draftImages;

    /**
     * 一条图片引用的归档结果。
     *
     * @param ref   已归一化的引用（清掉 {@code draftImageId}、补齐展示名）
     * @param mime  归一后的图片 MIME
     * @param bytes 图片原始字节
     */
    public record ArchivedImage(ImageReviewSchema.ImageRef ref, String mime, byte[] bytes) {
    }

    /**
     * 入队场景的归档结果。
     *
     * @param schemas             规范化后的 Schema 列表
     * @param archivedDrafts      本次把草稿图落成了会话附件（决定入队后要不要清理草稿目录）
     * @param storedAttachmentIds 本次新落盘的附件标识：落库失败时要回滚删除
     */
    public record ArchivedSchemas(List<ChatInputSchema> schemas, boolean archivedDrafts,
                                  List<String> storedAttachmentIds) {

        public ArchivedSchemas {
            schemas = schemas == null ? List.of() : List.copyOf(schemas);
            storedAttachmentIds = storedAttachmentIds == null ? List.of() : List.copyOf(storedAttachmentIds);
        }

        /** 无 Schema 的普通消息：没有草稿要归档，也没有新落盘文件要回滚。 */
        public static ArchivedSchemas empty() {
            return new ArchivedSchemas(List.of(), false, List.of());
        }
    }

    /**
     * 解析单条图片引用：草稿图落盘为会话附件，已归档的直接读回原字节。
     *
     * @param sessionId 会话标识
     * @param ref       图片引用（{@code draftImageId} 或 {@code attachmentId} 必居其一）
     * @return 归一化引用与字节
     * @throws ClientException 任一图片已失效
     */
    public ArchivedImage resolve(long sessionId, ImageReviewSchema.ImageRef ref) {
        if (ref.attachmentId() != null) {
            AttachmentContent content = sessionAttachments.readBytes(sessionId, ref.attachmentId())
                    .orElseThrow(() -> new ClientException(EXPIRED_IMAGE));
            UploadRules.ResolvedAttachmentType type = UploadRules.requireSupportedImage(content.meta().mime());
            return new ArchivedImage(new ImageReviewSchema.ImageRef(null, ref.attachmentId(),
                    displayName(ref, content.meta().name())), type.mime(), content.data());
        }
        return archiveDraft(sessionId, ref);
    }

    /**
     * 入队前归档：只把仍指向草稿目录的图片引用转成会话附件引用，已归档的原样保留。
     *
     * <p>入队不读已归档附件的字节：那份字节要等到派发时由格式化器读，入队多读一遍纯属浪费。</p>
     *
     * @param sessionId 会话标识
     * @param schemas   本次入队携带的 Schema
     * @return 规范化后的 Schema 与归档标记
     * @throws ClientException 任一草稿图已失效
     */
    public ArchivedSchemas archiveDraftReferences(long sessionId, List<ChatInputSchema> schemas) {
        if (schemas == null || schemas.isEmpty()) {
            return ArchivedSchemas.empty();
        }
        List<ChatInputSchema> normalized = new ArrayList<>(schemas.size());
        List<String> storedIds = new ArrayList<>();
        for (ChatInputSchema schema : schemas) {
            if (!(schema instanceof ImageReviewSchema review)) {
                normalized.add(schema);
                continue;
            }
            List<ImageReviewSchema.Item> items = new ArrayList<>(review.items().size());
            for (ImageReviewSchema.Item item : review.items()) {
                items.add(new ImageReviewSchema.Item(archivedRef(sessionId, item.cropImage(), storedIds),
                        item.rect(), item.comment()));
            }
            normalized.add(new ImageReviewSchema(archivedRef(sessionId, review.primaryImage(), storedIds), items));
        }
        return new ArchivedSchemas(normalized, !storedIds.isEmpty(), storedIds);
    }

    /** 已归档的引用原样返回；草稿引用落盘后换成会话附件引用，并登记新落盘的标识。 */
    private ImageReviewSchema.ImageRef archivedRef(long sessionId, ImageReviewSchema.ImageRef ref,
                                                   List<String> storedIds) {
        if (ref.draftImageId() == null) {
            return ref;
        }
        ArchivedImage archived = archiveDraft(sessionId, ref);
        storedIds.add(archived.ref().attachmentId());
        return archived.ref();
    }

    /** 草稿图落盘为会话附件：读草稿字节 → 校验 MIME 与格式 → 写入会话附件目录。 */
    private ArchivedImage archiveDraft(long sessionId, ImageReviewSchema.ImageRef ref) {
        DraftImageContent content = draftImages.read(sessionId, ref.draftImageId())
                .orElseThrow(() -> new ClientException(EXPIRED_IMAGE));
        String storedName = draftImages.find(sessionId, ref.draftImageId())
                .map(DraftStoredImage::name)
                .orElse(ref.draftImageId());
        UploadRules.ResolvedAttachmentType type = UploadRules.requireSupportedImage(content.mime());
        StoredAttachment stored = sessionAttachments.store(sessionId, type, storedName, content.data());
        return new ArchivedImage(new ImageReviewSchema.ImageRef(null, stored.id(), displayName(ref, storedName)),
                type.mime(), content.data());
    }

    /** 展示名优先取客户端声明的名字，缺省回落到落盘时的原始文件名。 */
    private static String displayName(ImageReviewSchema.ImageRef ref, String fallback) {
        return ref.name() != null ? ref.name() : fallback;
    }
}
