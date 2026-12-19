package com.summit.dp.shared.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.SpringApplication;

import java.io.File;

/**
 * 源码运行自动附加开发档，避免安装包沿用开发数据目录。
 *
 * <p>若外部已显式指定 {@code spring.profiles.active} / {@code SPRING_PROFILES_ACTIVE}
 * 或声明 {@code lingxi.runtime.mode=installed}，尊重外部配置而不强行追加 {@code dev}。</p>
 */
@Slf4j
public final class LocalDevelopmentLauncher {
    private LocalDevelopmentLauncher() {
    }

    public static void configure(SpringApplication application, File source) {
        String activeProp = System.getProperty("spring.profiles.active");
        String activeEnv = System.getenv("SPRING_PROFILES_ACTIVE");
        String runtimeMode = System.getProperty("lingxi.runtime.mode", System.getenv("LINGXI_RUNTIME_MODE"));
        boolean explicitProfile = (activeProp != null && !activeProp.isBlank())
                || (activeEnv != null && !activeEnv.isBlank());
        boolean installedMode = "installed".equalsIgnoreCase(runtimeMode);

        if (source != null && source.isDirectory() && !explicitProfile && !installedMode) {
            application.setAdditionalProfiles("dev");
            log.info("源码目录运行且未指定外部 profile，自动启用 dev 档位 (source={})", source.getAbsolutePath());
        } else {
            log.info("沿用外部运行配置 (profileProp={}, profileEnv={}, runtimeMode={})",
                    activeProp, activeEnv, runtimeMode);
        }
    }
}
