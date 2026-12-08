package com.summit.dp.session;

import com.summit.dp.session.application.port.SessionDraftImageStore;
import com.summit.dp.shared.utils.UploadRules;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * 草稿图片存储的内存替身。
 *
 * <p>只保证「按会话隔离、取走即消失」这两条与磁盘实现一致的语义；真实改名的原子性由
 * {@code LocalSessionDraftImageStore} 的磁盘用例验证。</p>
 */
public final class InMemorySessionDraftImageStore implements SessionDraftImageStore {

    private final Map<Long, Map<String, DraftStoredImage>> images = new HashMap<>();
    private final Map<Long, Map<String, byte[]>> payloads = new HashMap<>();
    private long counter;

    @Override
    public DraftStoredImage store(long sessionId, String mime, String originalName, byte[] data) {
        String id = String.format("%032x", ++counter);
        String name = originalName == null || originalName.isBlank() ? id + "." + extension(mime) : originalName;
        DraftStoredImage stored = new DraftStoredImage(id, name, mime, data.length);
        images.computeIfAbsent(sessionId, key -> new HashMap<>()).put(id, stored);
        payloads.computeIfAbsent(sessionId, key -> new HashMap<>()).put(id, data);
        return stored;
    }

    /** 用例准备数据：直接放一张图并返回它的标识。 */
    public String put(long sessionId, String name, byte[] data) {
        return store(sessionId, "image/png", name, data).id();
    }

    @Override
    public Optional<DraftImageContent> read(long sessionId, String imageId) {
        byte[] data = payloads.getOrDefault(sessionId, Map.of()).get(imageId);
        if (data == null) {
            return Optional.empty();
        }
        return find(sessionId, imageId).map(image -> new DraftImageContent(image.id(), image.mime(), data));
    }

    @Override
    public Optional<DraftStoredImage> find(long sessionId, String imageId) {
        return Optional.ofNullable(images.getOrDefault(sessionId, Map.of()).get(imageId));
    }

    @Override
    public List<DraftStoredImage> list(long sessionId) {
        return List.copyOf(images.getOrDefault(sessionId, Map.of()).values());
    }

    /** 模拟同盘改名：源文件就此消失，目标目录留一个同名文件。 */
    @Override
    public Optional<Path> moveTo(long sessionId, String imageId, Path targetDir) {
        DraftStoredImage image = images.getOrDefault(sessionId, Map.of()).get(imageId);
        byte[] data = payloads.getOrDefault(sessionId, Map.of()).get(imageId);
        if (image == null || data == null) {
            return Optional.empty();
        }
        discard(sessionId, imageId);
        try {
            Files.createDirectories(targetDir);
            Path target = targetDir.resolve(imageId + "." + extension(image.mime()));
            Files.write(target, data);
            return Optional.of(target);
        } catch (java.io.IOException failure) {
            return Optional.empty();
        }
    }

    /** 取走一张图（字节 + 元数据），模拟「搬到别处」之后草稿目录里不再有它。 */
    public byte[] take(long sessionId, String imageId) {
        byte[] data = payloads.getOrDefault(sessionId, Map.of()).get(imageId);
        discard(sessionId, imageId);
        return data;
    }

    @Override
    public boolean delete(long sessionId, String imageId) {
        boolean existed = images.getOrDefault(sessionId, Map.of()).containsKey(imageId);
        discard(sessionId, imageId);
        return existed;
    }

    @Override
    public void deleteSession(long sessionId) {
        images.remove(sessionId);
        payloads.remove(sessionId);
    }

    /** 现有图片数（断言「上传上限与清理」用）。 */
    public int count(long sessionId) {
        return images.getOrDefault(sessionId, Map.of()).size();
    }

    private void discard(long sessionId, String imageId) {
        images.getOrDefault(sessionId, new HashMap<>()).remove(imageId);
        payloads.getOrDefault(sessionId, new HashMap<>()).remove(imageId);
    }

    private static String extension(String mime) {
        String extension = UploadRules.imageExtension(mime);
        return extension == null ? "png" : extension;
    }

    /** 最近一次放进去的全部标识（用例里按顺序取用）。 */
    public List<String> ids(long sessionId) {
        return new ArrayList<>(images.getOrDefault(sessionId, Map.of()).keySet());
    }
}
