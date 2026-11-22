package com.summit.dp.session.infrastructure.draft;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.dp.session.application.port.SessionDraftStore;
import com.summit.dp.session.domain.model.SessionDraft;
import com.summit.dp.session.domain.model.SessionDraftImage;
import com.summit.dp.shared.exception.ClientException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 草稿文件的本机实现：{@code <数据目录>/drafts/<sessionId>.json}。
 *
 * <p><b>固定文件名 + 原子替换</b>：每个会话只有一个草稿文件，写入先落到 {@code <sessionId>.json.tmp}
 * 再改名覆盖。读者（切会话时读草稿）永远只看到某一版完整内容，不会读到写了一半的 JSON。</p>
 *
 * <p><b>读失败一律当没有草稿</b>：文件被外部删掉、手改坏、会话 id 不合法，都返回空。
 * 草稿只是输入框里的字，为它抛异常会让用户连会话都切不了。</p>
 */
@Slf4j
@Component
public class LocalSessionDraftFileStore implements SessionDraftStore {

    /** 数据目录下的子目录名：与 session-context、images 平级。 */
    private static final String DIRECTORY = "drafts";
    private static final String SUFFIX = ".json";
    /** 临时文件后缀：最终文件名是 {@code <sessionId>.json.tmp}。 */
    private static final String TEMP_SUFFIX = ".tmp";
    /** 会话标识直接参与文件名，只接受数字（雪花 id），禁止任何路径分隔或上跳。 */
    private static final Pattern SESSION_ID = Pattern.compile("^[0-9]{1,19}$");

    private final Path root;
    private final ObjectMapper mapper;
    /** 草稿正文上限，与聊天输入上限同源：超过它就不该落盘。 */
    private final int maxChars;

    public LocalSessionDraftFileStore(@Value("${lingxi.data.dir}") String dataDir,
                                      @Value("${lingxi.chat.input-max-chars:200000}") int maxChars,
                                      ObjectMapper mapper) {
        this.root = Path.of(dataDir).toAbsolutePath().normalize().resolve(DIRECTORY);
        this.maxChars = maxChars <= 0 ? 200000 : maxChars;
        this.mapper = mapper;
    }

    @Override
    public Optional<SessionDraft> read(long sessionId) {
        Path file;
        try {
            file = fileOf(sessionId);
        } catch (RuntimeException illegal) {
            return Optional.empty();
        }
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
            return Optional.empty();
        }
        try {
            StoredDraft stored = mapper.readValue(file.toFile(), StoredDraft.class);
            return Optional.of(toDraft(stored));
        } catch (IOException | RuntimeException failure) {
            // 草稿坏了不能阻塞用户切会话：按「没有草稿」处理，下一轮写入会把文件盖回去。
            log.warn("草稿文件无法解析，按无草稿处理: sessionId={}, error={}", sessionId, failure.toString());
            return Optional.empty();
        }
    }

    @Override
    public void write(long sessionId, String text, List<SessionDraftImage> images) {
        String body = text == null ? "" : text;
        List<SessionDraftImage> safeImages = images == null ? List.of() : List.copyOf(images);
        int chars = body.codePointCount(0, body.length());
        throwIf(chars > maxChars, "草稿内容不能超过 " + maxChars + " 个字符");
        if (body.isBlank() && safeImages.isEmpty()) {
            // 空内容等价清空：留着空壳只会让「有无草稿」的判定多一种情形。
            deleteOne(sessionId);
            return;
        }
        Path target = fileOf(sessionId);
        Path temp = tempFileOf(sessionId);
        byte[] payload = serialize(body, safeImages);
        try {
            Files.createDirectories(root);
            Files.write(temp, payload, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING,
                    StandardOpenOption.WRITE);
            // 改名之后草稿必须真的在盘上：不 fsync 就发布，断电会留下一个空文件。
            try (FileChannel channel = FileChannel.open(temp, StandardOpenOption.WRITE)) {
                channel.force(true);
            }
            publish(temp, target);
        } catch (IOException failure) {
            deleteQuietly(temp);
            throw new UncheckedIOException("草稿落盘失败: sessionId=" + sessionId, failure);
        }
    }

    @Override
    public void delete(Collection<Long> sessionIds) {
        if (sessionIds == null || sessionIds.isEmpty()) {
            return;
        }
        for (Long sessionId : sessionIds) {
            if (sessionId == null) {
                continue;
            }
            deleteOne(sessionId);
        }
    }

    @Override
    public List<Long> listSessionIds(int limit) {
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) {
            return List.of();
        }
        try (Stream<Path> children = Files.list(root)) {
            return children
                    // 草稿是**文件**（不是会话目录），判据必须落在文件名上。
                    .filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
                    .map(path -> path.getFileName().toString())
                    .filter(name -> name.endsWith(SUFFIX))
                    .map(name -> name.substring(0, name.length() - SUFFIX.length()))
                    .filter(name -> SESSION_ID.matcher(name).matches())
                    .limit(Math.max(limit, 1))
                    .map(Long::parseLong)
                    .toList();
        } catch (IOException failure) {
            log.warn("枚举草稿文件失败，跳过本轮: root={}, error={}", root, failure.toString());
            return List.of();
        }
    }

    @Override
    public boolean deleteIdle(long sessionId, Instant idleBefore) {
        Path file;
        try {
            file = fileOf(sessionId);
        } catch (RuntimeException illegal) {
            return false;
        }
        try {
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                return false;
            }
            Instant cutoff = idleBefore == null ? Instant.EPOCH : idleBefore;
            if (!Files.getLastModifiedTime(file, LinkOption.NOFOLLOW_LINKS).toInstant().isBefore(cutoff)) {
                // 还在写：可能正处在「已落临时文件、尚未改名」的窗口，这一轮不删。
                return false;
            }
            return Files.deleteIfExists(file);
        } catch (IOException | RuntimeException failure) {
            log.warn("清理无主草稿文件失败，留待下一轮: sessionId={}, error={}", sessionId, failure.toString());
            return false;
        }
    }

    /**
     * 清掉上次进程留下的临时文件。
     *
     * <p>启动时调用：正常的原子写会自己改名，留下的 {@code .json.tmp} 只可能是上一次崩在
     * 「写完临时文件、还没改名」之间 —— 那是死文件，没有任何读者。</p>
     *
     * @return 实际删掉的临时文件数
     */
    public int deleteTempFiles() {
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) {
            return 0;
        }
        int removed = 0;
        try (Stream<Path> children = Files.list(root)) {
            List<Path> candidates = new ArrayList<>(children.toList());
            for (Path child : candidates) {
                if (!child.getFileName().toString().endsWith(SUFFIX + TEMP_SUFFIX)) {
                    continue;
                }
                try {
                    if (Files.deleteIfExists(child)) {
                        removed++;
                    }
                } catch (IOException | RuntimeException failure) {
                    log.warn("删除草稿临时文件失败，留待后续清理: path={}, error={}", child, failure.toString());
                }
            }
        } catch (IOException failure) {
            log.warn("枚举草稿目录失败，跳过临时文件清理: root={}, error={}", root, failure.toString());
        }
        return removed;
    }

    /** 原子发布：同目录改名，读者只会看到完整的某一版。 */
    private static void publish(Path temp, Path target) throws IOException {
        try {
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException | UnsupportedOperationException unsupported) {
            // 只在异常文件系统上出现：退化成覆盖写，仍然是「一次改名」，不会读到半份。
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private byte[] serialize(String text, List<SessionDraftImage> images) {
        StoredDraft payload = new StoredDraft(text,
                images.stream().map(image -> new StoredImage(image.id(), image.name())).toList(),
                Instant.now());
        try {
            return mapper.writeValueAsBytes(payload);
        } catch (JsonProcessingException failure) {
            throw new UncheckedIOException("草稿内容无法序列化: sessionId=-", failure);
        }
    }

    private static SessionDraft toDraft(StoredDraft stored) {
        if (stored == null) {
            return SessionDraft.empty();
        }
        List<SessionDraftImage> images = stored.images() == null ? List.of()
                : stored.images().stream()
                        .map(image -> new SessionDraftImage(image.id(), image.name()))
                        .toList();
        return new SessionDraft(stored.text() == null ? "" : stored.text(), images,
                stored.updatedAt() == null ? Instant.EPOCH : stored.updatedAt()).normalized();
    }

    private void deleteOne(long sessionId) {
        try {
            Files.deleteIfExists(fileOf(sessionId));
        } catch (IOException | RuntimeException failure) {
            // 文件删不掉只是垃圾：库是权威，残留由孤儿清扫带走。
            log.warn("删除草稿文件失败，留待后续清理: sessionId={}, error={}", sessionId, failure.toString());
        }
    }

    private void deleteQuietly(Path path) {
        if (path == null) {
            return;
        }
        try {
            Files.deleteIfExists(path);
        } catch (IOException failure) {
            log.warn("删除草稿临时文件失败: path={}, error={}", path, failure.toString());
        }
    }

    /** 解析目标文件，并复核归一化后仍在草稿目录内（防路径穿越）。 */
    private Path fileOf(long sessionId) {
        Path file = root.resolve(fileName(sessionId)).normalize();
        throwIf(!file.startsWith(root), "会话ID不合法: " + sessionId);
        return file;
    }

    private Path tempFileOf(long sessionId) {
        Path file = root.resolve(fileName(sessionId) + TEMP_SUFFIX).normalize();
        throwIf(!file.startsWith(root), "会话ID不合法: " + sessionId);
        return file;
    }

    private static String fileName(long sessionId) {
        String raw = Long.toString(sessionId);
        if (!SESSION_ID.matcher(raw).matches()) {
            throw new ClientException("会话ID不合法: " + sessionId);
        }
        return raw + SUFFIX;
    }

    private void throwIf(boolean condition, String errorMessage) {
        if (condition) {
            throw new ClientException(errorMessage);
        }
    }

    /** 文件内容：{@code {"text":"...","images":[{"id","name"}],"updatedAt":"..."}}。 */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record StoredDraft(String text, List<StoredImage> images, Instant updatedAt) {
    }

    /** 图片引用：只落标识与名字，字节走图片缓存。 */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record StoredImage(String id, String name) {
    }
}
