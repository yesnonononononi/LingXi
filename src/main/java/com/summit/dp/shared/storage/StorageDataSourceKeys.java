package com.summit.dp.shared.storage;

/**
 * 连接串的唯一组装入口：运行期由 {@link StorageStartupGuardPostProcessor} 在环境就绪、数据源装配之前注入，
 * 测试库也走同一个方法，因此「生产用什么参数」只有一处可改。
 */
public final class StorageDataSourceKeys {
    public static final String DATASOURCE_URL_KEY = "spring.datasource.url";
    /** 文件库前缀：运行期只接受文件库，内存库重启即丢会话。 */
    public static final String FILE_URL_PREFIX = "jdbc:h2:file:";
    public static final String SET_TIME_ZONE_UTC = "SET TIME ZONE 'UTC'";

    private StorageDataSourceKeys() {
    }

    public static String h2Url(StorageLayout layout) {
        if (layout == null) {
            throw new IllegalArgumentException("拼 H2 URL 需要数据目录");
        }
        String base = layout.dataDir().resolve(H2Storage.JDBC_DATABASE_NAME).toString().replace('\\', '/');
        return FILE_URL_PREFIX + base
                + ";DB_CLOSE_ON_EXIT=FALSE;FILE_LOCK=FS;AUTO_SERVER=FALSE;WRITE_DELAY=0;TRACE_LEVEL_FILE=0;INIT="
                + SET_TIME_ZONE_UTC;
    }
}
