package com.summit.dp.remote.application;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import lombok.extern.slf4j.Slf4j;

/**
 * 启动期把本机桌面端的访问凭证写到状态目录，供 Electron 主进程读取后注入渲染层。
 *
 * <p><b>为什么必须由后端签发</b>：鉴权不设来源豁免，桌面端也要带 Bearer。而桌面端启动时还没有任何凭证，
 * 拿不到凭证就无法向自己要凭证 —— 这个先有鸡还是先有蛋的循环只能由后端在启动时就落盘解决。</p>
 *
 * <p><b>为什么明文落盘不降低安全性</b>：同目录下的 {@code secret.json} 就是签名密钥，读得到它就能自签
 * 任意 token；token 文件只是同一信任域里的便利拷贝，没有引入新的攻击面。</p>
 *
 * <p><b>顺序约束</b>：建库是优先级最高的 runner，本类晚一步执行，否则表还不存在。</p>
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
@ConditionalOnProperty(prefix = "lingxi.remote", name = "enabled", havingValue = "true", matchIfMissing = true)
public class RemoteDesktopCredentialPublisher implements ApplicationRunner {

    /** 凭证文件名；Electron 侧按同名读取。 */
    public static final String TOKEN_FILE_NAME = "desktop-token";

    private final RemoteDeviceService deviceService;
    private final RemoteAccessProperties properties;

    public RemoteDesktopCredentialPublisher(RemoteDeviceService deviceService,
                                            RemoteAccessProperties properties) {
        this.deviceService = deviceService;
        this.properties = properties;
    }

    @Override
    public void run(ApplicationArguments args) {
        prepareSecret();
        String token = deviceService.issueLocalDesktopToken();
        write(token);
        log.info("远程接入：本机桌面端凭证已就绪 path={}", tokenFile());
    }

    /** 提前把密钥落到磁盘：写不进去说明状态目录不可用，此时应当明确失败而不是等第一次请求才 401。 */
    private void prepareSecret() {
        try {
            Files.createDirectories(properties.stateDirectory());
        } catch (IOException e) {
            throw new IllegalStateException("远程接入状态目录不可用: " + properties.stateDirectory(), e);
        }
    }

    private void write(String token) {
        Path file = tokenFile();
        try {
            Files.writeString(file, token, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("本机桌面端凭证落盘失败: " + file, e);
        }
    }

    private Path tokenFile() {
        return properties.stateDirectory().resolve(TOKEN_FILE_NAME);
    }
}
