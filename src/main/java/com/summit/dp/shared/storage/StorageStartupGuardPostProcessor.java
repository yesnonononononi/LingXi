package com.summit.dp.shared.storage;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.boot.logging.DeferredLogFactory;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.util.ClassUtils;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;

/**
 * 设置行先选定目录，随后在连接池创建前拒绝未迁移的数据，并顺手压掉积累的死块。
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
            logFactory.getLog(StorageStartupGuardPostProcessor.class)
                    .info("存储目录检查完成: database=" + layout.databaseFile());
            compactBeforeDataSource(environment, layout);
        } catch (InvalidPathException failure) {
            throw new IllegalStateException("数据目录不是合法路径: lingxi.data.dir=" + raw, failure);
        }
    }

    private void compactBeforeDataSource(ConfigurableEnvironment environment, StorageLayout layout) {
        String datasourceUrl = environment.getProperty("spring.datasource.url", "");
        if (!datasourceUrl.isEmpty() && !datasourceUrl.startsWith("jdbc:h2:file:")) {
            return;
        }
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
