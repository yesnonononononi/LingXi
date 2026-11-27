package com.summit.dp.workflow.infrastructure.attachment;

import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.utils.ImageUploadRules;
import com.summit.dp.workflow.application.scheduled.ScheduledTaskAttachmentStore;
import com.summit.dp.workflow.domain.scheduled.model.ScheduledTaskAttachment;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 定时任务图片附件的磁盘存储实现：{@code <dataDir>/scheduled-attachments/<taskId>/<hash>.<ext>}。
 */
@Slf4j
@Component
public class ScheduledTaskAttachmentDirectory implements ScheduledTaskAttachmentStore {

    private static final Set<String> KNOWN_EXTENSIONS = Set.of("png", "jpg", "webp", "gif");
    private static final Pattern ATTACHMENT_ID = Pattern.compile("^[0-9a-f]{16}$");
    private static final int SHORT_HASH_LENGTH = 16;

    private final Path root;

    public ScheduledTaskAttachmentDirectory(@Value("${lingxi.data.dir}") String dataDir) {
        this.root = Path.of(dataDir).toAbsolutePath().normalize().resolve("scheduled-attachments");
    }

    @Override
    public ScheduledTaskAttachment store(long taskId, String fileName, String mime, byte[] data) {
        if (data == null || data.length == 0) {
            throw new ClientException("上传图片不能为空");
        }
        if (data.length > MAX_ATTACHMENT_BYTES) {
            throw new ClientException("单张图片大小不能超过 10MB");
        }
        String normalizedMime = ImageUploadRules.requireImageMime(mime);
        String extension = ImageUploadRules.requireSupportedFormat(normalizedMime);
        String id = shortHash(data);
        String storedFileName = id + "." + extension;
        Path directory = taskDirectory(taskId);
        Path target = directory.resolve(storedFileName);
        try {
            Files.createDirectories(directory);
            if (!Files.exists(target)) {
                Path temporary = directory.resolve(storedFileName + ".tmp");
                Files.write(temporary, data);
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            }
            return new ScheduledTaskAttachment(
                    id,
                    (fileName == null || fileName.isBlank()) ? storedFileName : fileName.trim(),
                    normalizedMime,
                    data.length,
                    taskId + "/" + storedFileName
            );
        } catch (IOException failure) {
            log.warn("保存定时任务图片附件失败: taskId={}", taskId, failure);
            throw new ClientException("保存定时任务图片失败，请重试");
        }
    }

    @Override
    public byte[] read(ScheduledTaskAttachment attachment) {
        Path file = resolve(attachment == null ? null : attachment.relPath());
        if (file == null) {
            throw new ClientException("定时任务图片附件不存在或已丢失: "
                    + (attachment == null ? "" : attachment.name()));
        }
        try {
            return Files.readAllBytes(file);
        } catch (IOException failure) {
            throw new ClientException("读取定时任务图片附件失败: " + attachment.name());
        }
    }

    @Override
    public Optional<byte[]> readOptional(ScheduledTaskAttachment attachment) {
        Path file = resolve(attachment == null ? null : attachment.relPath());
        if (file == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(Files.readAllBytes(file));
        } catch (IOException failure) {
            return Optional.empty();
        }
    }

    @Override
    public void deleteAttachment(long taskId, String attachmentId) {
        if (attachmentId == null || attachmentId.isBlank() || !ATTACHMENT_ID.matcher(attachmentId).matches()) {
            return;
        }
        Path directory = taskDirectory(taskId);
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        try (Stream<Path> children = Files.list(directory)) {
            for (Path child : children.toList()) {
                String name = child.getFileName().toString();
                if (name.startsWith(attachmentId + ".") && isOwnFile(child)) {
                    Files.deleteIfExists(child);
                }
            }
        } catch (IOException failure) {
            log.warn("删除定时任务单个附件失败: taskId={}, attachmentId={}", taskId, attachmentId, failure);
        }
    }

    @Override
    public void deleteTask(long taskId) {
        Path directory = taskDirectory(taskId);
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        try (Stream<Path> children = Files.list(directory)) {
            for (Path child : children.toList()) {
                if (!Files.isRegularFile(child, LinkOption.NOFOLLOW_LINKS)) {
                    continue;
                }
                String name = child.getFileName().toString();
                if (name.endsWith(".tmp") || isOwnFile(child)) {
                    Files.deleteIfExists(child);
                }
            }
            Files.deleteIfExists(directory);
        } catch (DirectoryNotEmptyException foreignLeft) {
            log.warn("定时任务附件目录残留非本实现文件，未删除目录: directory={}", directory);
        } catch (IOException failure) {
            log.warn("删除定时任务附件目录失败: taskId={}", taskId, failure);
        }
    }

    private Path resolve(String relPath) {
        if (relPath == null || relPath.isBlank()) {
            return null;
        }
        Path candidate = root.resolve(relPath).normalize();
        if (!candidate.startsWith(root) || !isOwnFile(candidate)) {
            return null;
        }
        try {
            if (!Files.isRegularFile(candidate)) {
                return null;
            }
            Path realRoot = root.toRealPath();
            Path realFile = candidate.toRealPath();
            return realFile.startsWith(realRoot) ? realFile : null;
        } catch (IOException missing) {
            return null;
        }
    }

    private static boolean isOwnFile(Path file) {
        String name = file.getFileName().toString();
        int dot = name.lastIndexOf('.');
        if (dot <= 0) {
            return false;
        }
        return ATTACHMENT_ID.matcher(name.substring(0, dot)).matches()
                && KNOWN_EXTENSIONS.contains(name.substring(dot + 1).toLowerCase(Locale.ROOT));
    }

    private static String shortHash(byte[] data) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(data)).substring(0, SHORT_HASH_LENGTH);
        } catch (NoSuchAlgorithmException impossible) {
            throw new UncheckedIOException(new IOException("SHA-256 不可用", impossible));
        }
    }

    private Path taskDirectory(long taskId) {
        return root.resolve(String.valueOf(taskId));
    }
}
