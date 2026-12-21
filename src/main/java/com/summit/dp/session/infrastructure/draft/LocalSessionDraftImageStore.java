package com.summit.dp.session.infrastructure.draft;

import com.summit.dp.session.application.port.SessionDraftImageStore;
import com.summit.dp.shared.exception.ClientException;import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.storage.DataDirectoryRoot;
import com.summit.dp.shared.storage.StorageLayout;
import com.summit.dp.shared.utils.UploadRules;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 草稿图片的本机实现：{@code <数据目录>/attachments/<sessionId>/draft/<id>.<ext>}。
 *
 * <p><b>文件名即标识</b>：32 位小写十六进制 uuid + 白名单后缀。原文件名不参与落盘，
 * 只在展示名里留一份（草稿 JSON 另有自己的 {@code name}）。</p>
 *
 * <p><b>不做尺寸上限</b>：单文件大小由 Spring multipart 的 10MB 兜住，这里再写一套只会
 * 出现两个上限值互相打架。</p>
 */
@Slf4j
@Component
public class LocalSessionDraftImageStore implements SessionDraftImageStore {

    /** 会话标识直接参与目录名，只接受数字（雪花 id），禁止任何路径分隔或上跳。 */
    private static final Pattern SESSION_ID = Pattern.compile("^[0-9]{1,19}$");
    /** 图片标识直接参与文件名，只接受 32 位小写十六进制。 */
    private static final Pattern IMAGE_ID = Pattern.compile("^[0-9a-f]{32}$");
    /** 写入用的临时后缀：最终文件名一次改名到位，读者看不到半张图。 */
    private static final String TEMP_SUFFIX = ".tmp";

    private final Path root;

    public LocalSessionDraftImageStore(@Value("${lingxi.data.dir}") String dataDir) {
        this.root = StorageLayout.of(dataDir).root(DataDirectoryRoot.ATTACHMENTS);
    }

    @Override
    public DraftStoredImage store(long sessionId, String mime, String originalName, byte[] data) {
        throwIf(data == null || data.length == 0, "图片内容不能为空");
        String extension = UploadRules.requireSupportedImageFormat(mime);
        String imageId = UUID.randomUUID().toString().replace("-", "").toLowerCase(Locale.ROOT);
        Path directory = draftDirectory(sessionId);
        Path target = fileIn(directory, imageId, extension);
        Path temp = target.resolveSibling(target.getFileName() + TEMP_SUFFIX);
        try {
            Files.createDirectories(directory);
            Files.write(temp, data, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING,
                    StandardOpenOption.WRITE);
            // 改名之后图片必须真的在盘上：不 fsync 就发布，断电会留下一个空文件。
            try (FileChannel channel = FileChannel.open(temp, StandardOpenOption.WRITE)) {
                channel.force(true);
            }
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException failure) {
            deleteQuietly(temp);
            log.warn("保存草稿图片失败: sessionId={}, mime={}", sessionId, mime, failure);
            throw new ClientException("保存图片失败，请重试");
        }
        String name = displayName(originalName, target);
        return new DraftStoredImage(imageId, name, mime.trim().toLowerCase(Locale.ROOT), data.length);
    }

    @Override
    public Optional<DraftImageContent> read(long sessionId, String imageId) {
        Path file = locate(sessionId, imageId);
        String mime = file == null ? null : mime(file);
        if (file == null || mime == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(new DraftImageContent(imageId, mime, Files.readAllBytes(file)));
        } catch (IOException failure) {
            log.warn("读取草稿图片失败: sessionId={}, imageId={}", sessionId, imageId, failure);
            return Optional.empty();
        }
    }

    @Override
    public Optional<DraftStoredImage> find(long sessionId, String imageId) {
        Path file = locate(sessionId, imageId);
        String mime = file == null ? null : mime(file);
        if (file == null || mime == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(new DraftStoredImage(imageId, file.getFileName().toString(), mime,
                    Files.size(file)));
        } catch (IOException failure) {
            log.warn("读取草稿图片信息失败: sessionId={}, imageId={}", sessionId, imageId, failure);
            return Optional.empty();
        }
    }

    @Override
    public List<DraftStoredImage> list(long sessionId) {
        Path directory = draftDirectoryOrNull(sessionId);
        if (directory == null || !Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
            return List.of();
        }
        List<DraftStoredImage> found = new ArrayList<>();
        try (Stream<Path> children = Files.list(directory)) {
            for (Path child : children.toList()) {
                if (!Files.isRegularFile(child, LinkOption.NOFOLLOW_LINKS) || !isOwnFile(child)) {
                    continue;
                }
                String name = child.getFileName().toString();
                String mime = mime(child);
                if (mime == null) {
                    continue;
                }
                found.add(new DraftStoredImage(imageId(name), name, mime, Files.size(child)));
            }
        } catch (IOException failure) {
            // 张数校验读不到目录就等于「没有图」：宁可少算，也不让一次上传整体失败。
            log.warn("枚举草稿图片失败: sessionId={}", sessionId, failure);
            return List.of();
        }
        return List.copyOf(found);
    }

    @Override
    public Optional<Path> moveTo(long sessionId, String imageId, Path targetDir) {
        if (targetDir == null) {
            return Optional.empty();
        }
        Path file = locate(sessionId, imageId);
        if (file == null) {
            return Optional.empty();
        }
        Path normalizedTarget = targetDir.toAbsolutePath().normalize();
        Path target = normalizedTarget.resolve(file.getFileName().toString()).normalize();
        if (!target.startsWith(normalizedTarget)) {
            // 目标目录来自调用方：出错时也不能把文件搬到目录之外。
            throw new ClientException("图片目标目录不合法");
        }
        try {
            Files.createDirectories(normalizedTarget);
            // 同盘改名：不读字节、不复制，源文件就此消失。
            Files.move(file, target, StandardCopyOption.REPLACE_EXISTING);
            return Optional.of(target);
        } catch (IOException failure) {
            log.warn("搬运草稿图片失败: sessionId={}, imageId={}, target={}", sessionId, imageId, targetDir, failure);
            return Optional.empty();
        }
    }

    @Override
    public boolean delete(long sessionId, String imageId) {
        Path file = locate(sessionId, imageId);
        if (file == null) {
            return false;
        }
        try {
            return Files.deleteIfExists(file);
        } catch (IOException failure) {
            log.warn("删除草稿图片失败: sessionId={}, imageId={}", sessionId, imageId, failure);
            return false;
        }
    }

    @Override
    public void deleteSession(long sessionId) {
        Path directory = draftDirectoryOrNull(sessionId);
        if (directory == null) {
            return;
        }
        try {
            if (Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
                try (Stream<Path> children = Files.list(directory)) {
                    for (Path child : children.toList()) {
                        if (Files.isRegularFile(child, LinkOption.NOFOLLOW_LINKS)) {
                            // 临时文件也是本次留下的，一并收掉。
                            Files.deleteIfExists(child);
                        }
                    }
                }
                Files.deleteIfExists(directory);
            }
            // 顺带收掉空着的会话目录：非空说明还并存着 files/ 等其它附件目录，直接忽略即可。
            try {
                Files.deleteIfExists(directory.getParent());
            } catch (DirectoryNotEmptyException ignored) {
            }
        } catch (IOException failure) {
            // 删不掉只是磁盘垃圾：库是权威，会话删除后还有孤儿清扫兜底。
            log.warn("删除草稿图片目录失败，留待后续清理: sessionId={}", sessionId, failure);
        }
    }

    /** 草稿目录；会话标识非法时拒绝（它直接参与路径拼装）。 */
    private Path draftDirectory(long sessionId) {
        String raw = Long.toString(sessionId);
        throwIf(!SESSION_ID.matcher(raw).matches(), "会话ID不合法: " + sessionId);
        Path directory = root.resolve(raw).resolve("draft").normalize();
        throwIf(!directory.startsWith(root), "会话ID不合法: " + sessionId);
        return directory;
    }

    /** 清理与枚举用：会话标识非法时返回 null（不该因为一个坏 id 让整批失败）。 */
    private Path draftDirectoryOrNull(long sessionId) {
        try {
            return draftDirectory(sessionId);
        } catch (RuntimeException illegal) {
            return null;
        }
    }

    private static Path fileIn(Path directory, String imageId, String extension) {
        throwIf(!IMAGE_ID.matcher(imageId).matches(), "图片标识不合法: " + imageId);
        Path file = directory.resolve(imageId + "." + extension).normalize();
        throwIf(!file.startsWith(directory), "图片标识不合法: " + imageId);
        return file;
    }

    /**
     * 按标识定位文件。
     *
     * <p>后缀只能从目录里读出来（同一标识只会有那一份文件），所以这里枚举目录；命中后仍要
     * 复核真实路径在目录内，防止有人把符号链接塞进来。</p>
     */
    private Path locate(long sessionId, String imageId) {
        if (imageId == null || !IMAGE_ID.matcher(imageId).matches()) {
            return null;
        }
        Path directory = draftDirectoryOrNull(sessionId);
        if (directory == null || !Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
            return null;
        }
        try (Stream<Path> children = Files.list(directory)) {
            for (Path child : children.toList()) {
                if (!Files.isRegularFile(child, LinkOption.NOFOLLOW_LINKS) || !isOwnFile(child)) {
                    continue;
                }
                if (!imageId.equals(imageId(child.getFileName().toString()))) {
                    continue;
                }
                Path candidate = child.toAbsolutePath().normalize();
                if (!candidate.startsWith(directory)) {
                    continue;
                }
                Path realFile = candidate.toRealPath();
                if (realFile.startsWith(directory.toRealPath())) {
                    return realFile;
                }
            }
            return null;
        } catch (IOException failure) {
            log.warn("定位草稿图片失败: sessionId={}, imageId={}", sessionId, imageId, failure);
            return null;
        }
    }

    /** 本实现的产物只有 {@code <32 位十六进制>.<白名单后缀>}；临时文件不算。 */
    private static boolean isOwnFile(Path file) {
        String name = file.getFileName().toString();
        int dot = name.lastIndexOf('.');
        if (dot <= 0) {
            return false;
        }
        return IMAGE_ID.matcher(name.substring(0, dot)).matches()
                && UploadRules.imageMimeByExtension(name.substring(dot + 1)) != null;
    }

    private static String imageId(String fileName) {
        int dot = fileName.lastIndexOf('.');
        return dot > 0 ? fileName.substring(0, dot) : fileName;
    }

    private static String mime(Path file) {
        return UploadRules.imageMimeByExtension(extension(file.getFileName().toString()));
    }

    private static String extension(String fileName) {
        int dot = fileName.lastIndexOf('.');
        return dot > 0 ? fileName.substring(dot + 1) : null;
    }

    /** 展示名只取文件名部分：原文件名可能带路径，不该出现在展示或日志里。 */
    private static String displayName(String originalName, Path target) {
        if (originalName == null || originalName.isBlank()) {
            return target.getFileName().toString();
        }
        String flattened = originalName.replace('\\', '/');
        String name = flattened.substring(flattened.lastIndexOf('/') + 1).trim();
        return name.isEmpty() ? target.getFileName().toString() : name;
    }

    private static void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException failure) {
            log.warn("删除草稿图片临时文件失败: path={}", path, failure);
        }
    }

    private static void throwIf(boolean condition, String err) {
        if (condition) {
            throw new ClientException(err);
        }
    }
}
