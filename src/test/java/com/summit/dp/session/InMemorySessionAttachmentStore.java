package com.summit.dp.session;

import com.summit.dp.session.application.port.SessionAttachmentStore;
import com.summit.dp.shared.utils.UploadRules;
import org.jspecify.annotations.Nullable;

import java.nio.file.Path;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** 测试用内存会话附件存储（支持图片与文档/文本附件，不落真实磁盘）。 */
public final class InMemorySessionAttachmentStore implements SessionAttachmentStore {

    private final Map<Long, Map<String, StoredRecord>> bySession = new ConcurrentHashMap<>();

    private record StoredRecord(StoredAttachment meta, byte[] data) {
    }

    @Override
    public StoredAttachment store(long sessionId, UploadRules.ResolvedAttachmentType type,
                                  String originalName, byte[] data, @Nullable String sourcePath) {
        byte[] copy = data == null ? new byte[0] : data.clone();
        if (type.kind() == UploadRules.AttachmentKind.IMAGE) {
            UploadRules.ensureImageSize(copy.length);
        } else {
            UploadRules.ensureDocumentSize(copy.length);
        }
        String id = UUID.randomUUID().toString().replace("-", "").toLowerCase(Locale.ROOT);
        String name = (originalName == null || originalName.isBlank()) ? id + "." + type.extension() : originalName;
        StoredAttachment meta = new StoredAttachment(id, name, type.mime(), type.extension(), type.kind().code(),
                copy.length, sourcePath);
        bySession.computeIfAbsent(sessionId, ignored -> new LinkedHashMap<>())
                .put(id, new StoredRecord(meta, copy));
        return meta;
    }

    @Override
    public Optional<AttachmentFile> locate(long sessionId, String attachmentId) {
        StoredRecord record = find(sessionId, attachmentId);
        return record == null ? Optional.empty() : Optional.of(new AttachmentFile(record.meta(), Path.of(attachmentId)));
    }

    @Override
    public Optional<AttachmentContent> readBytes(long sessionId, String attachmentId) {
        StoredRecord record = find(sessionId, attachmentId);
        return record == null ? Optional.empty() : Optional.of(new AttachmentContent(record.meta(), record.data().clone()));
    }

    @Override
    public void delete(long sessionId, Collection<String> attachmentIds) {
        Map<String, StoredRecord> map = bySession.get(sessionId);
        if (map == null || attachmentIds == null) {
            return;
        }
        for (String id : attachmentIds) {
            map.remove(id);
        }
    }

    @Override
    public void copyToSession(long sourceSessionId, long targetSessionId, Collection<String> attachmentIds) {
        if (sourceSessionId == targetSessionId || attachmentIds == null || attachmentIds.isEmpty()) {
            return;
        }
        for (String id : attachmentIds) {
            StoredRecord source = find(sourceSessionId, id);
            if (source == null) {
                continue;
            }
            bySession.computeIfAbsent(targetSessionId, ignored -> new LinkedHashMap<>())
                    .putIfAbsent(id, new StoredRecord(source.meta(), source.data().clone()));
        }
    }

    @Override
    public void deleteSession(long sessionId) {
        bySession.remove(sessionId);
    }

    @Override
    public List<Long> listSessionIds(int limit) {
        return bySession.keySet().stream().limit(Math.max(limit, 1)).toList();
    }

    @Override
    public boolean deleteSessionDirectory(long sessionId, Instant idleBefore) {
        return bySession.remove(sessionId) != null;
    }

    public boolean has(long sessionId, String attachmentId) {
        return find(sessionId, attachmentId) != null;
    }

    public int count(long sessionId) {
        Map<String, StoredRecord> map = bySession.get(sessionId);
        return map == null ? 0 : map.size();
    }

    private StoredRecord find(long sessionId, String attachmentId) {
        if (attachmentId == null) {
            return null;
        }
        Map<String, StoredRecord> map = bySession.get(sessionId);
        return map == null ? null : map.get(attachmentId);
    }
}
