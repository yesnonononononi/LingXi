package com.summit.dp.session.infrastructure.context;

import com.summit.dp.shared.storage.DataDirectoryRoot;
import com.summit.dp.shared.storage.StorageLayout;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 会话上下文落盘目录的唯一布局口径：{@code <数据目录>/session-context/<sessionId>/}。
 *
 * <p>已提交正文与运行中 WAL 写在同一棵目录树里，目录名、会话标识校验、原子发布与空目录回收
 * 只留这一份实现 —— 两边各抄一份，改一处漏一处就会出现「正文删了 WAL 还在」这类错位。</p>
 */
final class SessionContextFiles {

    /** 会话标识直接参与目录名，只接受数字（雪花 id），禁止任何路径分隔或上跳。 */
    private static final Pattern SESSION_ID = Pattern.compile("^[0-9]{1,19}$");

    private final Path root;

    SessionContextFiles(String dataDir) {
        this.root = StorageLayout.of(dataDir).root(DataDirectoryRoot.SESSION_CONTEXT);
    }

    /** 上下文根目录，供需要枚举会话目录的调用方使用。 */
    Path root() {
        return root;
    }

    /** 目录名是不是本实现建的会话目录名（枚举磁盘目录时用来过滤外来目录）。 */
    static boolean isSessionDirectoryName(String name) {
        return SESSION_ID.matcher(name).matches();
    }

    /** 会话目录：目录名就是会话标识，非法标识直接拒绝，绝不按它拼路径。 */
    Path sessionDirectory(long sessionId) {
        String raw = Long.toString(sessionId);
        if (!SESSION_ID.matcher(raw).matches()) {
            throw new IllegalStateException("非法的会话标识: sessionId=" + sessionId);
        }
        Path directory = root.resolve(raw).normalize();
        if (!directory.startsWith(root)) {
            throw new IllegalStateException("非法的会话标识: sessionId=" + sessionId);
        }
        return directory;
    }

    /**
     * 同目录原子改名发布。
     *
     * <p>覆盖式发布必须显式带上 {@code REPLACE_EXISTING}：原子改名是否替换既有目标文件是
     * 实现相关行为，不能靠碰运气。</p>
     */
    void publish(Path temp, Path target) throws IOException {
        try {
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException unsupported) {
            // 同一目录内理论上一定支持原子改名；退化路径只在异常文件系统上出现。
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /** 目录空了就回收，非空直接跳过：绝不把「删空目录」写成「删有内容的目录」。 */
    void deleteDirectoryIfEmpty(Path directory) throws IOException {
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        try (Stream<Path> entries = Files.list(directory)) {
            if (entries.findAny().isPresent()) {
                return;
            }
        }
        Files.deleteIfExists(directory);
    }

    /** 整目录删除：会话删除的落地动作。 */
    void deleteDirectory(Path directory) throws IOException {
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        try (Stream<Path> entries = Files.list(directory)) {
            for (Path entry : entries.toList()) {
                Files.deleteIfExists(entry);
            }
        }
        Files.deleteIfExists(directory);
    }

    /** 落盘已经失败时清残留临时文件：清理失败不能掩盖原始异常。 */
    static void deleteQuietly(Path file) {
        if (file == null) {
            return;
        }
        try {
            Files.deleteIfExists(file);
        } catch (IOException ignored) {
            // 临时文件是次要问题，原始异常才是要报出去的那个。
        }
    }
}
