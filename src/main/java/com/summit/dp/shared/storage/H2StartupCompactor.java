package com.summit.dp.shared.storage;

import org.apache.commons.logging.Log;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * 启动前按需压缩 H2 数据库文件，回收 MVStore 死块造成的体积膨胀。
 *
 * <p>必须在连接池创建之前执行：此时没有别的连接钉住 oldestVersionToKeep，死块才收得回来。</p>
 *
 * <p>判据只有文件大小。{@code INFORMATION_SCHEMA.SETTINGS} 里的 {@code info.CHUNK_COUNT} /
 * {@code info.CHUNKS_FILL_RATE} 只统计当前打开的那几个 chunk（实测 1.5 GB 的膨胀库也只报 5 个）、
 * 拿它当「要不要压」的开关，会在最后写入的 chunk 恰好较满时误判为紧凑，把压缩整段静默跳过。</p>
 *
 * <p>日志由调用方传入：启动期 slf4j 还没有 appender，只有 {@code DeferredLogFactory} 给的
 * {@code Log} 才会在日志系统就绪后重放。</p>
 */
public class H2StartupCompactor {

    private static final long BYTES_PER_MB = 1024L * 1024L;
    private static final int MIN_COMPACT_TIME_MS = 100;

    private final StorageLayout layout;
    private final String username;
    private final String password;
    private final boolean enabled;
    private final long minFileSizeBytes;
    private final int maxCompactTimeMs;
    private final Log log;

    public H2StartupCompactor(
            StorageLayout layout,
            String username,
            String password,
            boolean enabled,
            long minFileSizeMb,
            int maxCompactTimeMs,
            Log log) {
        this.layout = layout;
        this.username = username == null ? "" : username;
        this.password = password == null ? "" : password;
        this.enabled = enabled;
        this.minFileSizeBytes = Math.max(0L, minFileSizeMb) * BYTES_PER_MB;
        this.maxCompactTimeMs = Math.max(MIN_COMPACT_TIME_MS, maxCompactTimeMs);
        this.log = log;
    }

    /** 文件超过阈值时就执行限时压缩；返回是否真的执行了压缩。任何异常均记录后放行启动。 */
    public boolean compactIfNeeded() {
        if (!enabled) {
            log.info("跳过 H2 启动前压缩: reason=开关已关闭");
            return false;
        }
        Path dbFile = layout.databaseFile();
        if (!Files.isRegularFile(dbFile)) {
            log.info("跳过 H2 启动前压缩: reason=库文件不存在, database=" + dbFile);
            return false;
        }
        long beforeBytes = readFileSize(dbFile);
        if (beforeBytes < minFileSizeBytes) {
            log.info("跳过 H2 启动前压缩: reason=未达体积阈值, sizeMB=" + toMb(beforeBytes)
                    + ", thresholdMB=" + toMb(minFileSizeBytes));
            return false;
        }
        long startMs = System.currentTimeMillis();
        try {
            executeBoundedCompact(jdbcBasePath(layout));
        } catch (Exception failure) {
            log.warn("H2 启动前压缩失败，已跳过: database=" + dbFile + ", reason=" + failure.getMessage());
            return false;
        }
        long costMs = System.currentTimeMillis() - startMs;
        long afterBytes = readFileSize(dbFile);
        if (afterBytes >= beforeBytes) {
            // 压了却没瘦，说明死块比预算能搬的还多；这条必须可见，否则下次又是「看不出任何变化」。
            log.warn("H2 启动前压缩未回收空间: sizeMB=" + toMb(afterBytes) + ", maxCompactTimeMs="
                    + maxCompactTimeMs + ", costMs=" + costMs);
            return true;
        }
        log.info("完成 H2 启动前压缩: beforeMB=" + toMb(beforeBytes) + ", afterMB=" + toMb(afterBytes)
                + ", maxCompactTimeMs=" + maxCompactTimeMs + ", costMs=" + costMs);
        return true;
    }

    private void executeBoundedCompact(String base) throws SQLException {
        // 用普通 SHUTDOWN 配合 MAX_COMPACT_TIME，避免 SHUTDOWN COMPACT 无上限耗时阻塞启动。
        String compactUrl = "jdbc:h2:file:" + base + ";IFEXISTS=TRUE;MAX_COMPACT_TIME=" + maxCompactTimeMs;
        try (Connection conn = DriverManager.getConnection(compactUrl, username, password);
             Statement st = conn.createStatement()) {
            st.execute("SHUTDOWN");
        }
    }

    private static String jdbcBasePath(StorageLayout layout) {
        return layout.dataDir().resolve(H2Storage.JDBC_DATABASE_NAME).toString().replace('\\', '/');
    }

    private static long readFileSize(Path path) {
        try {
            return Files.size(path);
        } catch (IOException ignored) {
            return 0L;
        }
    }

    private static long toMb(long bytes) {
        return bytes / BYTES_PER_MB;
    }
}
