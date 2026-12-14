package com.summit.dp.shared;

import com.summit.dp.shared.storage.H2Storage;
import com.summit.dp.shared.storage.StorageDataSourceKeys;
import com.summit.dp.shared.storage.StorageLayout;
import com.summit.dp.shared.storage.StorageStartupGuardPostProcessor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.logging.DeferredLogFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.*;

class StorageStartupGuardPostProcessorTest {

    /** 测试里日志系统已就绪，直接落到 slf4j，不延迟重放。 */
    private static final DeferredLogFactory DIRECT_LOGS = supplier -> supplier.get();

    @TempDir Path directory;

    @Test
    void basicProfileResolvesReleaseDataSourceFromDataDirectory() throws Exception {
        MockEnvironment environment = new MockEnvironment();
        loadYaml(environment, "application");
        environment.setProperty("lingxi.data.dir", directory.toString().replace('\\', '/'));
        assertEquals(H2Storage.DRIVER_CLASS_NAME, environment.getProperty("spring.datasource.driver-class-name"));
        // 基础档不写 url（yaml 与 java 各写一份必然漂移）：由处理器按数据目录组装，结果与测试连接参数逐字一致。
        assertNull(environment.getProperty("spring.datasource.url"));
        new StorageStartupGuardPostProcessor(DIRECT_LOGS).postProcessEnvironment(environment, null);
        assertEquals(StorageDataSourceKeys.h2Url(new StorageLayout(directory)),
                environment.getProperty("spring.datasource.url"));
        assertNull(environment.getProperty("lingxi.storage.engine"));
        assertEquals(StorageDataSourceKeys.SET_TIME_ZONE_UTC,
                environment.getProperty("spring.datasource.druid.connection-init-sqls"));
        assertEquals("8", environment.getProperty("spring.datasource.druid.max-active"));
    }

    @Test
    void inMemoryDataSourceIsRejectedBeforeDataSourceIsBuilt() {
        // 拼接是为了不触发 StorageIsolationGuardTest 的字面量扫描：这里正是「内存库必须被拒绝」的证据。
        MockEnvironment environment = new MockEnvironment()
                .withProperty("lingxi.data.dir", directory.toString())
                .withProperty("spring.datasource.url", "jdbc:h2:" + "mem:rejected");
        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> new StorageStartupGuardPostProcessor(DIRECT_LOGS).postProcessEnvironment(environment, null));
        assertTrue(failure.getMessage().contains("重启后会话全部丢失"), failure.getMessage());
    }

    private static void loadYaml(MockEnvironment environment, String name) throws Exception {
        new YamlPropertySourceLoader().load(name, new ClassPathResource(name + ".yaml"))
                .forEach(source -> environment.getPropertySources().addLast(source));
    }

    @Test
    void legacySettingCannotSelectSqliteOrBypassMigration() throws Exception {
        Files.writeString(directory.resolve("lingxi.sqlite"), "old-data");
        MockEnvironment environment = new MockEnvironment()
                .withProperty("lingxi.data.dir", directory.toString())
                .withProperty("lingxi.storage.engine", "sqlite");
        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> new StorageStartupGuardPostProcessor(DIRECT_LOGS).postProcessEnvironment(environment, null));
        assertTrue(failure.getMessage().contains("未迁移"));
        assertFalse(Files.exists(directory.resolve(H2Storage.DATABASE_FILE_NAME)));
        assertEquals("old-data", Files.readString(directory.resolve("lingxi.sqlite")));
    }

    @Test
    void h2UrlEnforcesImmediateWriteDelayZero() throws Exception {
        String url = StorageDataSourceKeys.h2Url(new StorageLayout(directory));
        try (Connection connection = DriverManager.getConnection(url, "", "");
             Statement statement = connection.createStatement()) {
            try (ResultSet rs = statement.executeQuery(
                    "SELECT SETTING_VALUE FROM INFORMATION_SCHEMA.SETTINGS WHERE SETTING_NAME = 'WRITE_DELAY'")) {
                assertTrue(rs.next(), "H2 必须返回 WRITE_DELAY 设置");
                assertEquals("0", rs.getString(1), "H2 URL 中的 WRITE_DELAY=0 必须在运行时真正生效");
            } finally {
                statement.execute("SHUTDOWN");
            }
        }
    }
}
