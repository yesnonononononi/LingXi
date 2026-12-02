package com.summit.dp.shared.config;

import org.springframework.boot.SpringApplication;

import java.io.File;

/** 源码运行单独启用开发档，避免安装包沿用相同的档位而访问开发数据。 */
public final class LocalDevelopmentLauncher {
    private LocalDevelopmentLauncher() {
    }

    public static void configure(SpringApplication application, File source) {
        if (source != null && source.isDirectory()) {
            application.setAdditionalProfiles("dev");
        }
    }
}
