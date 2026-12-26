package com.summit.lx;

import com.summit.lx.shared.config.LocalDevelopmentLauncher;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.system.ApplicationHome;
import org.springframework.context.ConfigurableApplicationContext;

@SpringBootApplication
public class LingXiApplication {

    private static final Object LIFECYCLE_LOCK = new Object();
    /**
     * 当前运行中的 Spring 容器句柄。
     *
     * <p>置位：{@link #main(String[])} 启动完成时写入；清除：{@link #shutdownEmbedded()}
     * 或新一轮启动前取出并关闭；启动失败抛异常时不置位。</p>
     */
    private static volatile ConfigurableApplicationContext activeContext;

    public static void main(String[] args) {
        shutdownEmbedded();
        SpringApplication application = new SpringApplication(LingXiApplication.class);
        LocalDevelopmentLauncher.configure(application, new ApplicationHome(LingXiApplication.class).getSource());
        ConfigurableApplicationContext context = application.run(args);
        synchronized (LIFECYCLE_LOCK) {
            activeContext = context;
        }
    }

    /**
     * 优雅关闭内嵌模式下拉起的 Spring 容器，释放 Tomcat、H2 与 SSH 隧道等资源。
     */
    public static void shutdownEmbedded() {
        ConfigurableApplicationContext toClose;
        synchronized (LIFECYCLE_LOCK) {
            toClose = activeContext;
            activeContext = null;
        }
        if (toClose != null) {
            toClose.close();
        }
    }

}
