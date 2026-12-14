package com.summit.dp.shared.api.controller;

import com.summit.dp.shared.config.StartupReadiness;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 启动就绪探针：桌面端启动器在拉起后端后轮询它，而不是等到端口能连就当作可用。
 *
 * <p>返回裸状态码（200 / 503）而不是 {@code Result}：调用方是启动器，它只关心「能不能开始发请求」，
 * 不需要业务信封。探测期间后端可能连数据库都还没建好，因此这里不能依赖任何仓储。</p>
 */
@RestController
@RequestMapping("/startup")
public class ReadinessController {

    private final StartupReadiness readiness;

    public ReadinessController(StartupReadiness readiness) {
        this.readiness = readiness;
    }

    /** 启动期准备是否已完成；未完成返回 503，调用方应继续等待。 */
    @GetMapping("/ready")
    public ResponseEntity<Void> ready() {
        return readiness.isReady()
                ? ResponseEntity.ok().build()
                : ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
    }
}
