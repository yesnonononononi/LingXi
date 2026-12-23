package com.summit.lx.session.infrastructure.context;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.conversation.message.Message;
import com.summit.lx.session.application.port.SessionContextInflightStore;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 运行中模型上下文 WAL 的本机实现：{@code <数据目录>/session-context/<sessionId>/inflight-<executionId>.jsonl}。
 *
 * <p>写入只用 {@link FileOutputStream} 追写或写临时文件后原子改名，不调用 {@code fsync}，
 * 避免轮末高频阻塞；使用 {@code FileOutputStream} 而非 {@code FileChannel/Files.newBufferedWriter}，
 * 保证取消置位线程中断标记时仍可写完收尾。</p>
 */
@Slf4j
@Component
public class LocalSessionContextInflightStore implements SessionContextInflightStore {

    private static final String PREFIX = "inflight-";
    private static final String SUFFIX = ".jsonl";
    private static final String TEMP_SUFFIX = ".part";
    private static final Pattern EXECUTION_ID = Pattern.compile("^[0-9]{1,19}$");

    /** 与正文共用同一棵目录树，布局与原子发布的口径统一在 {@link SessionContextFiles}。 */
    private final SessionContextFiles files;
    private final ObjectMapper mapper;

    public LocalSessionContextInflightStore(@Value("${lingxi.data.dir}") String dataDir, ObjectMapper mapper) {
        this.files = new SessionContextFiles(dataDir);
        this.mapper = mapper;
    }

    @Override
    public void rewrite(long sessionId, String executionId, List<Message> messages) {
        if (messages == null) {
            throw new IllegalArgumentException("模型上下文不能为空: sessionId=" + sessionId);
        }
        Path directory = files.sessionDirectory(sessionId);
        Path target = inflightFile(directory, executionId);
        Path temp = null;
        try {
            Files.createDirectories(directory);
            String token = UUID.randomUUID().toString().replace("-", "");
            temp = directory.resolve(PREFIX + executionId + "-" + token + TEMP_SUFFIX);
            try (BufferedWriter writer = openWriter(temp, false)) {
                writeMessages(writer, messages);
            }
            files.publish(temp, target);
        } catch (IOException failure) {
            SessionContextFiles.deleteQuietly(temp);
            throw new UncheckedIOException("重写运行中上下文 WAL 失败: sessionId=" + sessionId
                    + ", executionId=" + executionId, failure);
        }
    }

    @Override
    public boolean append(long sessionId, String executionId, List<Message> deltaMessages) {
        Path directory = files.sessionDirectory(sessionId);
        Path target = inflightFile(directory, executionId);
        if (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
            return false;
        }
        if (deltaMessages.isEmpty()) {
            return true;
        }
        try (BufferedWriter writer = openWriter(target, true)) {
            writeMessages(writer, deltaMessages);
            return true;
        } catch (IOException failure) {
            throw new UncheckedIOException("追加运行中上下文 WAL 失败: sessionId=" + sessionId
                    + ", executionId=" + executionId, failure);
        }
    }

    @Override
    public Optional<List<Message>> readTolerant(long sessionId, String executionId) {
        Path directory;
        Path target;
        try {
            directory = files.sessionDirectory(sessionId);
            target = inflightFile(directory, executionId);
        } catch (RuntimeException illegal) {
            log.warn("非法运行中上下文 WAL 路径，跳过恢复: sessionId={}, executionId={}, error={}",
                    sessionId, executionId, illegal.toString());
            return Optional.empty();
        }
        if (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
            return Optional.empty();
        }
        List<Message> messages = new ArrayList<>();
        try (BufferedReader reader = Files.newBufferedReader(target, StandardCharsets.UTF_8)) {
            String current = nextNonBlankLine(reader);
            int lineNumber = 0;
            while (current != null) {
                lineNumber++;
                String next = nextNonBlankLine(reader);
                boolean isLast = (next == null);
                try {
                    messages.add(mapper.readValue(current, Message.class));
                } catch (IOException parseFailure) {
                    if (isLast) {
                        // 崩溃瞬间最后一行的写入可能尚未落完，忽略残行并保留之前完整轮次。
                        log.warn("运行中上下文 WAL 尾行损坏，丢弃残行保留前缀: sessionId={}, executionId={}, line={}",
                                sessionId, executionId, lineNumber);
                        break;
                    }
                    log.warn("运行中上下文 WAL 中间行损坏，放弃合入: sessionId={}, executionId={}, line={}, error={}",
                            sessionId, executionId, lineNumber, parseFailure.toString());
                    return Optional.empty();
                }
                current = next;
            }
        } catch (IOException failure) {
            log.warn("读取运行中上下文 WAL 失败，放弃合入: sessionId={}, executionId={}, error={}",
                    sessionId, executionId, failure.toString());
            return Optional.empty();
        }
        return messages.isEmpty() ? Optional.empty() : Optional.of(messages);
    }

    @Override
    public void deleteAllForSession(long sessionId) {
        Path directory;
        try {
            directory = files.sessionDirectory(sessionId);
        } catch (RuntimeException illegal) {
            return;
        }
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        try {
            try (Stream<Path> entries = Files.list(directory)) {
                for (Path entry : entries.toList()) {
                    String name = entry.getFileName().toString();
                    if (Files.isRegularFile(entry, LinkOption.NOFOLLOW_LINKS) && isOwnInflightFile(name)) {
                        Files.deleteIfExists(entry);
                    }
                }
            }
            files.deleteDirectoryIfEmpty(directory);
        } catch (IOException | RuntimeException failure) {
            log.warn("清理会话运行中上下文 WAL 失败，留待后续清理: sessionId={}, error={}",
                    sessionId, failure.toString());
        }
    }

    private static boolean isOwnInflightFile(String name) {
        if (!name.startsWith(PREFIX)) {
            return false;
        }
        return name.endsWith(SUFFIX) || name.endsWith(TEMP_SUFFIX);
    }

    private BufferedWriter openWriter(Path file, boolean append) throws IOException {
        return new BufferedWriter(new OutputStreamWriter(
                new FileOutputStream(file.toFile(), append), StandardCharsets.UTF_8));
    }

    private void writeMessages(BufferedWriter writer, List<Message> messages) throws IOException {
        for (Message message : messages) {
            writer.write(mapper.writeValueAsString(message));
            writer.write('\n');
        }
        writer.flush();
    }

    private static String nextNonBlankLine(BufferedReader reader) throws IOException {
        String line;
        while ((line = reader.readLine()) != null) {
            if (!line.isBlank()) {
                return line;
            }
        }
        return null;
    }

    /** 运行中文件路径：只接受数字执行标识，绝不会拼出目录外的路径。 */
    private Path inflightFile(Path directory, String executionId) {
        if (executionId == null || !EXECUTION_ID.matcher(executionId).matches()) {
            throw new IllegalArgumentException("非法的执行标识: executionId=" + executionId);
        }
        return directory.resolve(PREFIX + executionId + SUFFIX);
    }
}
