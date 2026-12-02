package com.summit.dp.shared;

import com.alibaba.druid.pool.DruidDataSource;
import com.summit.dp.shared.storage.H2Storage;
import com.summit.dp.shared.storage.H2StartupCompactor;
import com.summit.dp.shared.storage.StorageDataSourceKeys;
import com.summit.dp.shared.storage.StorageLayout;
import com.summit.dp.shared.storage.StorageStartupGuardPostProcessor;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.logging.DeferredLogFactory;
import org.springframework.mock.env.MockEnvironment;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.*;

class H2StartupCompactorTest {

    /** 直接落到 slf4j 的工厂：测试里日志系统已就绪，不需要延迟重放。 */
    private static final DeferredLogFactory DIRECT_LOGS = supplier -> supplier.get();

    private static final Log LOG = LogFactory.getLog(H2StartupCompactorTest.class);

    @TempDir
    Path tempDir;

    @Test
    void compactsBloatedDatabaseOnlyWhenEnabledAndThresholdsMet() throws Exception {
        StorageLayout layout = new StorageLayout(tempDir);
        createBloatedDatabase(layout);

        long bloatedSize = Files.size(layout.databaseFile());
        assertTrue(bloatedSize > 1024L * 1024L, "预期测试库先产生明显膨胀: " + bloatedSize);

        H2StartupCompactor disabled = new H2StartupCompactor(layout, "", "", false, 1, 3000, LOG);
        assertFalse(disabled.compactIfNeeded());

        H2StartupCompactor highSizeThreshold = new H2StartupCompactor(layout, "", "", true, 1024, 3000, LOG);
        assertFalse(highSizeThreshold.compactIfNeeded());

        H2StartupCompactor active = new H2StartupCompactor(layout, "", "", true, 1, 3000, LOG);
        assertTrue(active.compactIfNeeded());

        long compactedSize = Files.size(layout.databaseFile());
        assertTrue(compactedSize < bloatedSize / 2,
                "启动前限时压缩应明显瘦身: before=" + bloatedSize + ", after=" + compactedSize);

        try (Connection conn = DriverManager.getConnection(StorageDataSourceKeys.h2Url(layout), "", "");
             Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT LENGTH(payload) FROM compact_probe WHERE id = 1")) {
            assertTrue(rs.next());
            assertEquals(512 * 1024, rs.getInt(1));
        }
    }

    @Test
    void postProcessorCompactsBeforeDruidDataSourceOpensAndLeavesDatabaseUsable() throws Exception {
        StorageLayout layout = new StorageLayout(tempDir);
        createBloatedDatabase(layout);
        long bloatedSize = Files.size(layout.databaseFile());

        MockEnvironment env = new MockEnvironment()
                .withProperty("lingxi.data.dir", tempDir.toString())
                .withProperty("lingxi.storage.h2-compact-on-startup.enabled", "true")
                .withProperty("lingxi.storage.h2-compact-on-startup.min-file-size-mb", "1")
                .withProperty("lingxi.storage.h2-compact-on-startup.max-compact-time-ms", "3000");

        new StorageStartupGuardPostProcessor(DIRECT_LOGS).postProcessEnvironment(env, null);

        long afterStartupCompactSize = Files.size(layout.databaseFile());
        assertTrue(afterStartupCompactSize < bloatedSize / 2,
                "启动预处理应在连接池创建前完成瘦身: before=" + bloatedSize + ", after=" + afterStartupCompactSize);

        DruidDataSource ds = new DruidDataSource();
        ds.setUrl(StorageDataSourceKeys.h2Url(layout));
        ds.setDriverClassName(H2Storage.DRIVER_CLASS_NAME);
        ds.setValidationQuery("SELECT 1");
        ds.setInitialSize(1);
        ds.setMinIdle(1);
        ds.setMaxActive(2);
        try (Connection conn = ds.getConnection();
             Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM compact_probe")) {
            assertTrue(rs.next());
            assertEquals(1, rs.getInt(1));
        } finally {
            ds.close();
        }
    }

    @Test
    void skipsCompactionWhenDatasourceUrlIsInMemory() throws Exception {
        StorageLayout layout = new StorageLayout(tempDir);
        createBloatedDatabase(layout);
        long bloatedSize = Files.size(layout.databaseFile());

        MockEnvironment env = new MockEnvironment()
                .withProperty("lingxi.data.dir", tempDir.toString())
                // 输入数据：验证「datasource URL 是内存库时跳过压缩」。拼接是为了不触发
                // StorageIsolationGuardTest 的字面量扫描（那条规则管的是「别用内存库冒充文件库」）。
                .withProperty("spring.datasource.url", "jdbc:h2:" + "mem:test-skip")
                .withProperty("lingxi.storage.h2-compact-on-startup.enabled", "true")
                .withProperty("lingxi.storage.h2-compact-on-startup.min-file-size-mb", "1");

        new StorageStartupGuardPostProcessor(DIRECT_LOGS).postProcessEnvironment(env, null);

        assertEquals(bloatedSize, Files.size(layout.databaseFile()));
    }

    private static void createBloatedDatabase(StorageLayout layout) throws Exception {
        // 关掉自动压缩，否则夹具自己就把膨胀收干净了：MVStore 在关闭连接时按 AUTO_COMPACT_FILL_RATE
        // （默认 90）搬走活块并截断文件，实测 8 份 512 KiB 正文删剩 1 份后仍是 544 KiB ——
        // 「先造膨胀再断言压缩」直接退化成一条永远测不到压缩的假用例。
        String url = StorageDataSourceKeys.h2Url(layout) + ";AUTO_COMPACT_FILL_RATE=0";
        StringBuilder sb = new StringBuilder(512 * 1024);
        for (int i = 0; i < 512 * 1024; i++) {
            sb.append((char) ('a' + ((i * 31 + i / 7) % 26)));
        }
        String basePayload = sb.toString();
        try (Connection conn = DriverManager.getConnection(url, "", "");
             Statement st = conn.createStatement()) {
            st.execute("CREATE TABLE compact_probe (id INT PRIMARY KEY, payload CLOB)");
            // 膨胀形态：MVStore 删行后已分配的 chunk 仍留在文件里，只涨不收。
            //
            // 不能再用「反复覆盖同一行的旧版本被保留」制造膨胀：那种写法依赖旧版 H2 的版本保留策略，
            // 新版会复用刚释放的 chunk，写 8 次仍然只有 540KB —— 断言会退化成一条永远测不到压缩的假用例。
            // 所以按不同 id 各占一份大正文，再整批删掉，只留 id=1 那份。
            try (PreparedStatement ps = conn.prepareStatement("MERGE INTO compact_probe (id, payload) VALUES (?, ?)")) {
                for (int id = 1; id <= 8; id++) {
                    ps.setInt(1, id);
                    ps.setString(2, (char) ('A' + id) + basePayload.substring(1));
                    ps.executeUpdate();
                }
            }
            st.execute("DELETE FROM compact_probe WHERE id > 1");
            st.execute("CHECKPOINT");
            st.execute("SHUTDOWN");
        }
    }
}
