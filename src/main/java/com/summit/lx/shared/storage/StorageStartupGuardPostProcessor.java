package com.summit.lx.shared.storage;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.boot.logging.DeferredLogFactory;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.util.ClassUtils;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Map;

/**
 * 设置行先选定目录，随后在连接池创建前定死数据源、拒绝未迁移的数据，并顺手压掉积累的死块。
 *
 * <p>数据源必须在这一步定死：库位置写在 {@code spring.datasource.url} 里，装配连接池时就已固定。
 * 缺省不读任何 yaml 的连接串 —— 由 {@link StorageDataSourceKeys#h2Url} 按数据目录组装，
 * 避免「没选档位时 Spring Boot 静默回落到内存库」那种一句话不说就把会话丢掉的行为。</p>
 *
 * <p>日志必须走 {@link DeferredLogFactory}：本处理器跑在 {@code EnvironmentPostProcessor} 阶段，
 * 此时 {@code LoggingApplicationListener} 还没初始化，直接 slf4j 打出来的每一行都会静默丢掉。</p>
 */
public class StorageStartupGuardPostProcessor implements EnvironmentPostProcessor, Ordered {

    private final DeferredLogFactory logFactory;

    public StorageStartupGuardPostProcessor(DeferredLogFactory logFactory) {
        this.logFactory = logFactory;
    }

    @Override
    public int getOrder() { return Ordered.LOWEST_PRECEDENCE; }

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        String raw = environment.getProperty("lingxi.data.dir", "${user.home}/.lingxi/data");
        try {
            StorageLayout layout = new StorageLayout(Path.of(environment.resolvePlaceholders(raw).trim()));
            new StorageEngineGuard().requireStartable(layout,
                    ClassUtils.isPresent(H2Storage.DRIVER_CLASS_NAME, null));
            resolveDataSourceUrl(environment, layout);
            logFactory.getLog(StorageStartupGuardPostProcessor.class)
                    .info("存储目录检查完成: database=" + layout.databaseFile()
                            + "，datasource=" + environment.getProperty(StorageDataSourceKeys.DATASOURCE_URL_KEY));
            compactBeforeDataSource(environment, layout);
        } catch (InvalidPathException failure) {
            throw new IllegalStateException("数据目录不是合法路径: lingxi.data.dir=" + raw, failure);
        }
    }

    /**
     * 缺省口径即发版口径；只有开发档显式覆盖（H2 混合模式是真的差异，不是重复抄写）。
     *
     * <p>非文件库一律拒绝：内存库不落 {@link H2Storage#DATABASE_FILE_NAME}，进程退出后会话、消息、
     * 轮次、执行与设备台账全部消失，而界面上不会报任何错。</p>
     */
    private void resolveDataSourceUrl(ConfigurableEnvironment environment, StorageLayout layout) {
        String configured = environment.getProperty(StorageDataSourceKeys.DATASOURCE_URL_KEY, "");
        if (configured.isBlank()) {
            environment.getPropertySources().addFirst(new MapPropertySource("lingxiDataSourceUrl",
                    Map.of(StorageDataSourceKeys.DATASOURCE_URL_KEY, StorageDataSourceKeys.h2Url(layout))));
            return;
        }
        if (!configured.startsWith(StorageDataSourceKeys.FILE_URL_PREFIX)) {
            throw new IllegalStateException("数据源必须是 H2 文件库（" + StorageDataSourceKeys.FILE_URL_PREFIX
                    + "），当前 URL=" + configured + "：内存库不会落盘，重启后会话全部丢失。"
                    + "请去掉该覆盖项，或改用 --lingxi.data.dir 指定数据目录。");
        }
    }

    private void compactBeforeDataSource(ConfigurableEnvironment environment, StorageLayout layout) {
        boolean enabled = environment.getProperty("lingxi.storage.h2-compact-on-startup.enabled", Boolean.class, true);
        long minFileSizeMb = environment.getProperty("lingxi.storage.h2-compact-on-startup.min-file-size-mb", Long.class, 256L);
        int maxCompactTimeMs = environment.getProperty("lingxi.storage.h2-compact-on-startup.max-compact-time-ms", Integer.class, 60000);
        String username = environment.getProperty("spring.datasource.username", "");
        String password = environment.getProperty("spring.datasource.password", "");
        new H2StartupCompactor(layout, username, password, enabled, minFileSizeMb, maxCompactTimeMs,
                logFactory.getLog(H2StartupCompactor.class))
                .compactIfNeeded();
    }
}
