package com.summit.dp.session.application.port;

import com.summit.dp.shared.utils.UploadRules;

import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * 会话临时文档/文本附件的存储端口（对应 {@code <dataDir>/attachments/<sessionId>/files/}）。
 *
 * <p>上传即落盘为无意义 32 位标识文件，前端绝不持有真实磁盘路径；发送与排队固化正文后
 * 清理本轮消费的附件，未发送的附件随会话删除一并清理。</p>
 */
public interface SessionAttachmentStore {

    /** 已落盘附件的元数据。 */
    record StoredAttachment(String id, String name, String mime, String extension, String kind, long size) {
    }

    /** 已落盘附件在磁盘上的定位结果。 */
    record AttachmentFile(StoredAttachment meta, Path path) {
    }

    /** 附件元数据与原始字节。 */
    record AttachmentContent(StoredAttachment meta, byte[] data) {
    }

    /** 保存一个已校验格式的文档/文本附件。 */
    StoredAttachment store(long sessionId, UploadRules.ResolvedAttachmentType type, String originalName, byte[] data);

    /** 定位单个附件（做会话隔离与符号链接逃逸校验）。 */
    Optional<AttachmentFile> locate(long sessionId, String attachmentId);

    /** 读取单个附件的元数据与完整字节。 */
    Optional<AttachmentContent> readBytes(long sessionId, String attachmentId);

    /** 枚举当前会话尚未消费的附件列表。 */
    List<StoredAttachment> list(long sessionId);

    /** 删除指定附件（发送落库或入队固化后调用）。 */
    void delete(long sessionId, Collection<String> attachmentIds);

    /** 删除整个会话下的附件目录（会话删除时调用）。 */
    void deleteSession(long sessionId);

    /**
     * 列出磁盘上已留有附件目录的会话 id（只读目录名，不打开任何附件）。
     *
     * <p>孤儿清扫用它枚举候选：目录名不是数字的一律跳过 —— 那不是本实现的产物。</p>
     *
     * @param limit 单批上限
     */
    List<Long> listSessionIds(int limit);

    /**
     * 删除某个会话的整个 {@code attachments/<sessionId>} 目录，**但只在目录已经静止时**。
     *
     * <p>这里删的是会话级目录本身：它下面同时挂着 {@code files/}（文档附件）与 {@code draft/}
     * （草稿图片），两者都随会话一起死，判定标准也只能是「会话行还在不在」。
     * {@code idleBefore} 是安全线：目录里还有比它更新的文件，说明可能有一次上传正在落盘。</p>
     *
     * @param sessionId  会话 id
     * @param idleBefore 静止时间线（早于它才算静止）
     * @return 是否真的删掉了目录
     */
    boolean deleteSessionDirectory(long sessionId, java.time.Instant idleBefore);
}
