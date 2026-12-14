package com.summit.dp.shared.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 后端是否已经完成启动期准备。
 *
 * <p><b>为什么端口开放不等于可用</b>：Spring Boot 先启动 Web 服务器（端口开始监听），
 * 之后才执行 {@code ApplicationRunner}：建库迁移、状态目录与签署密钥落盘、接入码下发都在那里。
 * 这段窗口里 HTTP 请求打得到，但库表还没建、接入码还没下发，客户端会拿到「接入码无效」
 * 或建表异常这类与真实原因无关的错误。</p>
 *
 * <p>{@link ApplicationReadyEvent} 在全部 runner 执行完之后才发布，因此它就是「启动期真的走完」
 * 的判据。客户端启动流程以 {@code /startup/ready} 返回 200 作为后端可用信号。</p>
 */
@Slf4j
@Component
public class StartupReadiness {

    private volatile boolean ready;

    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        ready = true;
        log.info("启动期准备完成：就绪探针开始放行");
    }

    /** 启动期准备是否已完成。 */
    public boolean isReady() {
        return ready;
    }
}
