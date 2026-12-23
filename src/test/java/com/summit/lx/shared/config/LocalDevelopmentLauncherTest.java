package com.summit.lx.shared.config;

import com.summit.lx.LingXiApplication;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedConstruction;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.logging.LoggingApplicationListener;
import org.springframework.boot.system.ApplicationHome;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class LocalDevelopmentLauncherTest {
    @TempDir
    Path temporary;

    @Test
    void sourceEntryPointActivatesLocalIsolation() {
        try (MockedConstruction<SpringApplication> applications = mockConstruction(SpringApplication.class);
             MockedConstruction<ApplicationHome> homes = mockConstruction(ApplicationHome.class,
                     (home, construction) -> when(home.getSource()).thenReturn(temporary.toFile()))) {
            LingXiApplication.main(new String[0]);
            verify(applications.constructed().getFirst()).setAdditionalProfiles("dev");
        }
    }

    @Test
    void sourceStartupUsesIsolatedDataAndConfigEvenWhenInstalledSettingsPointElsewhere() throws Exception {
        Path installedConfig = temporary.resolve("home/.lingxi/config");
        Files.createDirectories(installedConfig);
        Files.writeString(installedConfig.resolve("settings.json"),
                "[{\"id\":1,\"dataDir\":\"installed-data-must-not-be-used\"}]");
        SpringApplication application = new SpringApplication(EmptyConfiguration.class);
        application.setListeners(application.getListeners().stream()
                .filter(listener -> !(listener instanceof LoggingApplicationListener)).toList());
        LocalDevelopmentLauncher.configure(application, Files.createDirectory(temporary.resolve("classes")).toFile());

        try (ConfigurableApplicationContext context = application.run(
                "--user.dir=" + temporary.resolve("checkout"), "--user.home=" + temporary.resolve("home"),
                "--spring.main.web-application-type=none", "--spring.main.banner-mode=off")) {
            Environment environment = context.getEnvironment();
            String root = temporary.resolve("checkout") + "/.lingxi/development";
            assertEquals(root + "/data", environment.getProperty("lingxi.data.dir"));
            assertEquals(root + "/skill", environment.getProperty("lingxi.skill.dir"));
            assertEquals(root + "/sandbox", environment.getProperty("lingxi.sandbox.state-directory"));
            assertEquals(root + "/remote", environment.getProperty("lingxi.remote.state-directory"));
            assertEquals(root + "/logs", environment.getProperty("lingxi.log.dir"));
            assertEquals("8089", environment.getProperty("server.port"));
            for (String key : new String[]{"settings", "mcp", "model", "provider", "personalization"}) {
                assertTrue(environment.getProperty("lingxi.config." + key + ".path").startsWith(root + "/config/"));
            }
            assertEquals(root + "/config", environment.getProperty("lingxi.config.sandbox-security.directory"));
            String devUrl = environment.getProperty("spring.datasource.url");
            assertTrue(devUrl != null && devUrl.contains("AUTO_SERVER=TRUE"),
                    "开发配置必须开启 AUTO_SERVER=TRUE，实际=" + devUrl);
            assertFalse(devUrl.contains("FILE_LOCK=FS"),
                    "AUTO_SERVER=TRUE 不能与 FILE_LOCK=FS 共存，实际=" + devUrl);
            assertFalse(devUrl.contains("DB_CLOSE_ON_EXIT=FALSE"),
                    "AUTO_SERVER=TRUE 不能与 DB_CLOSE_ON_EXIT=FALSE 共存，实际=" + devUrl);
            assertTrue(devUrl.startsWith("jdbc:h2:file:" + root + "/data/lingxi-h2;"),
                    "开发库 URL 必须指向隔离开发目录，实际=" + devUrl);
            try (Connection first = DriverManager.getConnection(devUrl, "", "")) {
                try (Connection second = DriverManager.getConnection(devUrl, "", "");
                     Statement query = second.createStatement()) {
                    assertTrue(query.executeQuery("SELECT 1").next(), "混合模式下第二连接必须可查询");
                } finally {
                    try (Statement shutdown = first.createStatement()) {
                        shutdown.execute("SHUTDOWN");
                    }
                }
            }
        }
    }

    @Test
    void packagedStartupKeepsInstalledPortAndDirectories() throws Exception {
        SpringApplication application = new SpringApplication(EmptyConfiguration.class);
        application.setListeners(application.getListeners().stream()
                .filter(listener -> !(listener instanceof LoggingApplicationListener)).toList());
        LocalDevelopmentLauncher.configure(application, Files.createFile(temporary.resolve("app.jar")).toFile());

        try (ConfigurableApplicationContext context = application.run(
                "--spring.profiles.active=prod",
                "--user.home=" + temporary.resolve("packaged-home"),
                "--spring.main.web-application-type=none", "--spring.main.banner-mode=off")) {
            assertEquals("8088", context.getEnvironment().getProperty("server.port"));
            assertEquals(temporary.resolve("packaged-home") + "/.lingxi/data",
                    context.getEnvironment().getProperty("lingxi.data.dir"));
            String packagedUrl = context.getEnvironment().getProperty("spring.datasource.url");
            assertTrue(packagedUrl != null && packagedUrl.contains("AUTO_SERVER=FALSE"),
                    "安装包配置必须保持 AUTO_SERVER=FALSE，实际=" + packagedUrl);
            assertTrue(packagedUrl.contains("FILE_LOCK=FS"),
                    "安装包配置必须保持 FILE_LOCK=FS，实际=" + packagedUrl);
        }
    }

    @Test
    void bareStartupWithoutProfileStillUsesFileDatabase() throws Exception {
        // 裸启动（java -jar，不选档位）曾静默回落到 Spring Boot 的内嵌内存库：
        // 建表正常、界面正常，进程一退会话就全没。这里钉住缺省口径必须是文件库。
        SpringApplication application = new SpringApplication(EmptyConfiguration.class);
        application.setListeners(application.getListeners().stream()
                .filter(listener -> !(listener instanceof LoggingApplicationListener)).toList());

        try (ConfigurableApplicationContext context = application.run(
                "--user.home=" + temporary.resolve("bare-home"),
                "--spring.main.web-application-type=none", "--spring.main.banner-mode=off")) {
            String url = context.getEnvironment().getProperty("spring.datasource.url");
            String dataDir = (temporary.resolve("bare-home") + "/.lingxi/data").replace('\\', '/');
            assertTrue(url != null && url.startsWith("jdbc:h2:file:" + dataDir + "/lingxi-h2;"),
                    "裸启动必须连文件库，实际=" + url);
            assertTrue(url.contains("FILE_LOCK=FS") && url.contains("AUTO_SERVER=FALSE"),
                    "裸启动必须按单进程独占口径打开库文件，实际=" + url);
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class EmptyConfiguration {
    }
}
