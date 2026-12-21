package com.summit.dp.session.infrastructure.attachment;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.dp.session.application.port.SessionAttachmentStore;
import com.summit.dp.shared.exception.ClientException;import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.storage.DataDirectoryRoot;
import com.summit.dp.shared.storage.StorageLayout;
import com.summit.dp.shared.utils.UploadRules;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 会话统一附件的本机磁盘实现：{@code <数据目录>/attachments/<sessionId>/files/<id>.<ext>}，
 * 统一托管用户图片、Office 文档与纯文本附件。
 *
 * <p>与草稿图片 {@code draft/} 平级存放，每个附件附带一份同名 {@code .meta.json} 保存原始展示名与 MIME；
 * 原文件名只进展示元数据，绝不参与文件路径拼接。</p>
 */
@Slf4j
@Component
public class LocalSessionAttachmentStore implements SessionAttachmentStore {

    /** 会话标识直接参与目录名，只接受纯数字（雪花 id）。 */
    private static final Pattern SESSION_ID = Pattern.compile("^[0-9]{1,19}$");
    /** 附件标识只接受 32 位小写十六进制 uuid。 */
    private static final Pattern ATTACHMENT_ID = Pattern.compile("^[0-9a-f]{32}$");
    private static final String META_SUFFIX = ".meta.json";
    private static final String TEMP_SUFFIX = ".tmp";
    /** 来源路径上限：它是给模型看的定位提示，超长宁可回退文件名也不往上下文里塞垃圾。 */
    private static final int MAX_SOURCE_PATH_CHARS = 400;

    private final Path root;
    private final ObjectMapper objectMapper;

    public LocalSessionAttachmentStore(@Value("${lingxi.data.dir}") String dataDir, ObjectMapper objectMapper) {
        this.root = StorageLayout.of(dataDir).root(DataDirectoryRoot.ATTACHMENTS);
        this.objectMapper = objectMapper;
    }

    @Override
    public StoredAttachment store(long sessionId, UploadRules.ResolvedAttachmentType type,
                                  String originalName, byte[] data, @Nullable String sourcePath) {
        throwIf(type == null, "附件类型不能为空");
        String extension = type.extension();
        if (type.kind() == UploadRules.AttachmentKind.IMAGE) {
            UploadRules.ensureImageSize(data == null ? 0 : data.length);
            throwIf(extension == null || UploadRules.imageMimeByExtension(extension) == null,
                    "暂不支持的图片格式: " + extension);
        } else {
            UploadRules.ensureDocumentSize(data == null ? 0 : data.length);
            throwIf(extension == null || !UploadRules.isSupportedDocumentExtension(extension),
                    "暂不支持的附件格式: " + extension);
        }

        String id = UUID.randomUUID().toString().replace("-", "").toLowerCase(Locale.ROOT);
        Path directory = filesDirectory(sessionId);
        Path target = fileIn(directory, id + "." + extension);
        Path metaFile = fileIn(directory, id + META_SUFFIX);
        String name = displayName(originalName, target);
        StoredAttachment meta = new StoredAttachment(id, name, type.mime(), extension, type.kind().code(), data.length,
                normalizeSourcePath(sourcePath));

        try {
            Files.createDirectories(directory);
            atomicWrite(target, data);
            atomicWrite(metaFile, objectMapper.writeValueAsBytes(meta));
            return meta;
        } catch (IOException failure) {
            deleteQuietly(target);
            deleteQuietly(metaFile);
            log.warn("保存会话附件失败: sessionId={}, ext={}", sessionId, extension, failure);
            throw new ClientException("保存附件失败，请重试");
        }
    }

    @Override
    public Optional<AttachmentFile> locate(long sessionId, String attachmentId) {
        if (attachmentId == null || !ATTACHMENT_ID.matcher(attachmentId).matches()) {
            return Optional.empty();
        }
        Path directory = filesDirectoryOrNull(sessionId);
        if (directory == null || !Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
            return Optional.empty();
        }
        try {
            Path realDir = directory.toRealPath();
            Path metaPath = resolveInsideReal(directory, realDir, attachmentId + META_SUFFIX);
            if (metaPath == null) {
                return Optional.empty();
            }
            StoredAttachment meta = objectMapper.readValue(Files.readAllBytes(metaPath), StoredAttachment.class);
            if (meta == null || !attachmentId.equals(meta.id())
                    || !UploadRules.isSupportedAttachmentExtension(meta.extension())) {
                return Optional.empty();
            }
            Path dataPath = resolveInsideReal(directory, realDir, attachmentId + "." + meta.extension());
            if (dataPath == null) {
                return Optional.empty();
            }
            return Optional.of(new AttachmentFile(meta, dataPath));
        } catch (IOException failure) {
            log.warn("定位会话附件失败: sessionId={}, attachmentId={}", sessionId, attachmentId, failure);
            return Optional.empty();
        }
    }

    @Override
    public Optional<AttachmentContent> readBytes(long sessionId, String attachmentId) {
        return locate(sessionId, attachmentId).flatMap(found -> {
            try {
                return Optional.of(new AttachmentContent(found.meta(), Files.readAllBytes(found.path())));
            } catch (IOException failure) {
                log.warn("读取会话附件失败: sessionId={}, attachmentId={}", sessionId, attachmentId, failure);
                return Optional.empty();
            }
        });
    }

    @Override
    public void delete(long sessionId, Collection<String> attachmentIds) {
        if (attachmentIds == null || attachmentIds.isEmpty()) {
            return;
        }
        Path directory = filesDirectoryOrNull(sessionId);
        if (directory == null || !Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        Set<String> targetIds = new HashSet<>();
        for (String id : attachmentIds) {
            if (id != null && ATTACHMENT_ID.matcher(id).matches()) {
                targetIds.add(id);
            }
        }
        if (targetIds.isEmpty()) {
            return;
        }
        try (Stream<Path> children = Files.list(directory)) {
            for (Path child : children.toList()) {
                if (!Files.isRegularFile(child, LinkOption.NOFOLLOW_LINKS)) {
                    continue;
                }
                String id = extractAttachmentId(child.getFileName().toString());
                if (id != null && targetIds.contains(id)) {
                    Files.deleteIfExists(child);
                }
            }
        } catch (IOException failure) {
            log.warn("删除已消费会话附件失败: sessionId={}", sessionId, failure);
        }
    }

    @Override
    public void copyToSession(long sourceSessionId, long targetSessionId, Collection<String> attachmentIds) {
        if (sourceSessionId == targetSessionId || attachmentIds == null || attachmentIds.isEmpty()) {
            return;
        }
        Set<String> uniqueIds = new LinkedHashSet<>();
        for (String id : attachmentIds) {
            if (id != null && ATTACHMENT_ID.matcher(id).matches()) {
                uniqueIds.add(id);
            }
        }
        if (uniqueIds.isEmpty()) {
            return;
        }
        Path targetDirectory = filesDirectory(targetSessionId);
        try {
            Files.createDirectories(targetDirectory);
        } catch (IOException failure) {
            log.warn("创建目标会话附件目录失败: targetSessionId={}", targetSessionId, failure);
            throw new ClientException("复制会话附件失败");
        }
        for (String id : uniqueIds) {
            Optional<AttachmentFile> located = locate(sourceSessionId, id);
            if (located.isEmpty()) {
                log.warn("分叉复制附件时源文件缺失，已跳过: sourceSessionId={}, attachmentId={}", sourceSessionId, id);
                continue;
            }
            StoredAttachment meta = located.get().meta();
            Path targetData = fileIn(targetDirectory, meta.id() + "." + meta.extension());
            Path targetMeta = fileIn(targetDirectory, meta.id() + META_SUFFIX);
            if (Files.exists(targetData, LinkOption.NOFOLLOW_LINKS)
                    && Files.exists(targetMeta, LinkOption.NOFOLLOW_LINKS)) {
                continue;
            }
            try {
                byte[] bytes = Files.readAllBytes(located.get().path());
                atomicWrite(targetData, bytes);
                atomicWrite(targetMeta, objectMapper.writeValueAsBytes(meta));
            } catch (IOException failure) {
                deleteQuietly(targetData);
                deleteQuietly(targetMeta);
                log.warn("分叉复制附件失败: sourceSessionId={}, targetSessionId={}, attachmentId={}",
                        sourceSessionId, targetSessionId, id, failure);
                throw new ClientException("复制会话附件失败");
            }
        }
    }

    @Override
    public void deleteSession(long sessionId) {
        Path directory = filesDirectoryOrNull(sessionId);
        if (directory == null) {
            return;
        }
        try {
            if (Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
                try (Stream<Path> children = Files.list(directory)) {
                    for (Path child : children.toList()) {
                        if (Files.isRegularFile(child, LinkOption.NOFOLLOW_LINKS)) {
                            Files.deleteIfExists(child);
                        }
                    }
                }
                Files.deleteIfExists(directory);
            }
            try {
                Files.deleteIfExists(directory.getParent());
            } catch (DirectoryNotEmptyException ignored) {
                // 父目录下可能还并存 draft/ 目录，非空时不视为失败。
            }
        } catch (IOException failure) {
            log.warn("删除会话附件目录失败: sessionId={}", sessionId, failure);
        }
    }

    @Override
    public List<Long> listSessionIds(int limit) {
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) {
            return List.of();
        }
        try (Stream<Path> children = Files.list(root)) {
            return children
                    .filter(path -> Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS))
                    .map(path -> path.getFileName().toString())
                    .filter(name -> SESSION_ID.matcher(name).matches())
                    .limit(Math.max(limit, 1))
                    .map(Long::parseLong)
                    .toList();
        } catch (IOException failure) {
            log.warn("枚举附件会话目录失败，跳过本轮: root={}", root, failure);
            return List.of();
        }
    }

    /**
     * 删掉整个会话附件目录（含 {@code files/} 与草稿图片的 {@code draft/}）。
     *
     * <p>判据是「整棵树都静止」：只要有任何一层条目比 {@code idleBefore} 更新，就说明可能有一次
     * 上传正处在「已落盘、尚未被引用」的窗口里，这一轮整体放过。</p>
     */
    @Override
    public boolean deleteSessionDirectory(long sessionId, Instant idleBefore) {
        Path directory = filesDirectoryOrNull(sessionId);
        if (directory == null) {
            return false;
        }
        Path sessionDirectory = directory.getParent();
        try {
            if (!Files.isDirectory(sessionDirectory, LinkOption.NOFOLLOW_LINKS)) {
                return false;
            }
            if (!isTreeIdleSince(sessionDirectory, idleBefore)) {
                return false;
            }
            deleteRecursively(sessionDirectory);
            return true;
        } catch (IOException failure) {
            log.warn("删除会话附件目录失败，留待下一轮: sessionId={}", sessionId, failure);
            return false;
        }
    }

    /** 整棵树里没有任何条目比 {@code idleBefore} 更新，就认为它已静止。 */
    private static boolean isTreeIdleSince(Path directory, Instant idleBefore) throws IOException {
        Instant cutoff = idleBefore == null ? Instant.EPOCH : idleBefore;
        try (Stream<Path> entries = Files.walk(directory)) {
            return entries.allMatch(entry -> {
                try {
                    return Files.getLastModifiedTime(entry, LinkOption.NOFOLLOW_LINKS).toInstant().isBefore(cutoff);
                } catch (IOException probeFailed) {
                    // 读不到时间就当作「不静止」：宁可不删，也不要删掉还在写的那份。
                    return false;
                }
            });
        }
    }

    private static void deleteRecursively(Path directory) throws IOException {
        List<Path> entries;
        try (Stream<Path> walk = Files.walk(directory)) {
            entries = new ArrayList<>(walk.toList());
        }
        // 逆序删除：子项先删，父目录才不会因非空而失败。
        entries.sort(Comparator.comparingInt(Path::getNameCount).reversed());
        for (Path entry : entries) {
            Files.deleteIfExists(entry);
        }
    }

    private Path filesDirectory(long sessionId) {
        String raw = Long.toString(sessionId);
        throwIf(!SESSION_ID.matcher(raw).matches(), "会话ID不合法: " + sessionId);
        Path directory = root.resolve(raw).resolve("files").normalize();
        throwIf(!directory.startsWith(root), "会话ID不合法: " + sessionId);
        return directory;
    }

    private Path filesDirectoryOrNull(long sessionId) {
        try {
            return filesDirectory(sessionId);
        } catch (RuntimeException illegal) {
            return null;
        }
    }

    private static Path fileIn(Path directory, String fileName) {
        Path file = directory.resolve(fileName).normalize();
        throwIf(!file.startsWith(directory), "附件路径不合法: " + fileName);
        return file;
    }

    private static Path resolveInsideReal(Path directory, Path realDir, String fileName) throws IOException {
        Path candidate = directory.resolve(fileName).toAbsolutePath().normalize();
        if (!candidate.startsWith(directory) || !Files.isRegularFile(candidate, LinkOption.NOFOLLOW_LINKS)) {
            return null;
        }
        Path realFile = candidate.toRealPath();
        return realFile.startsWith(realDir) ? realFile : null;
    }

    private static void atomicWrite(Path target, byte[] data) throws IOException {
        Path temp = target.resolveSibling(target.getFileName() + TEMP_SUFFIX);
        try {
            Files.write(temp, data, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING,
                    StandardOpenOption.WRITE);
            try (FileChannel channel = FileChannel.open(temp, StandardOpenOption.WRITE)) {
                channel.force(true);
            }
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException failure) {
            deleteQuietly(temp);
            throw failure;
        }
    }

    private static String extractAttachmentId(String fileName) {
        int dot = fileName.indexOf('.');
        if (dot <= 0) {
            return null;
        }
        String prefix = fileName.substring(0, dot);
        return ATTACHMENT_ID.matcher(prefix).matches() ? prefix : null;
    }

    private static String displayName(String originalName, Path target) {
        if (originalName == null || originalName.isBlank()) {
            return target.getFileName().toString();
        }
        String flattened = originalName.replace('\\', '/');
        String name = flattened.substring(flattened.lastIndexOf('/') + 1).trim();
        return name.isEmpty() ? target.getFileName().toString() : name;
    }

    /**
     * 归一工作区来源路径：只接受相对工作区的正斜杠路径，绝对路径、含 {@code ..} 段或过长一律丢弃。
     *
     * <p>客户端传什么都要过这一道：它是会写进 meta 并拼进模型上下文的字符串。</p>
     */
    private static @Nullable String normalizeSourcePath(@Nullable String raw) {
        if (raw == null) {
            return null;
        }
        String path = raw.trim().replace('\\', '/');
        while (path.startsWith("./")) {
            path = path.substring(2);
        }
        if (path.isEmpty() || path.startsWith("/") || path.length() > MAX_SOURCE_PATH_CHARS) {
            return null;
        }
        if (path.length() > 1 && path.charAt(1) == ':') {
            return null;
        }
        for (String segment : path.split("/")) {
            if ("..".equals(segment)) {
                return null;
            }
        }
        return path;
    }

    private static void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException failure) {
            log.warn("删除会话附件临时文件失败: path={}", path, failure);
        }
    }

    private static void throwIf(boolean condition, String err) {
        if (condition) {
            throw new ClientException(err);
        }
    }
}
