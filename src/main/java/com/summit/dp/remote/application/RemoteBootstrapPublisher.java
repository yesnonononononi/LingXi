package com.summit.dp.remote.application;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * 启动期准备接入层需要的全部本地状态，并在必要时开一次接入窗口。
 *
 * <p><b>不再落盘任何 token</b>：旧实现把后端签好的桌面端凭证写进状态目录，读它即等于持有身份。
 * 现在凭证由客户端自己用私钥换，后端只提供接入码 —— 读得到状态目录的人拿到的是一张「可以申请身份」
 * 的入场券，而不是身份本身。</p>
 *
 * <p><b>顺序约束</b>：建库是优先级最高的 runner，本类晚一步执行，否则 {@code remote_device} 还不存在。</p>
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
@ConditionalOnProperty(prefix = "lingxi.remote", name = "enabled", havingValue = "true", matchIfMissing = true)
public class RemoteBootstrapPublisher implements ApplicationRunner {

    /** 旧凭证体系的遗留文件：一把 HMAC 根密钥与一张直接可用的桌面端 token。 */
    private static final List<String> LEGACY_FILES = List.of("secret.json", "desktop-token");

    private final RemoteSigningKeyStore signingKeys;
    private final RemoteInstance instance;
    private final RemoteBootstrapCodes codes;
    private final RemoteDeviceService devices;
    private final RemoteAccessProperties properties;

    public RemoteBootstrapPublisher(RemoteSigningKeyStore signingKeys, RemoteInstance instance,
                                    RemoteBootstrapCodes codes, RemoteDeviceService devices,
                                    RemoteAccessProperties properties) {
        this.signingKeys = signingKeys;
        this.instance = instance;
        this.codes = codes;
        this.devices = devices;
        this.properties = properties;
    }

    @Override
    public void run(ApplicationArguments args) {
        prepareStateDirectory();
        // 提前把密钥与实例标识落盘：写不进去说明状态目录不可用，应当此刻就明确失败，
        // 而不是等第一个客户端接入时才报错。
        signingKeys.keyPair();
        instance.id();
        removeLegacyFiles();
        codes.arm(devices.hasDesktop());
        log.info("远程接入：后端已就绪 instanceId={} fingerprint={} state={}",
                instance.id(), signingKeys.fingerprint(), properties.stateDirectory());
    }

    private void prepareStateDirectory() {
        try {
            RemoteStateFiles.prepareDirectory(properties.stateDirectory());
        } catch (IOException e) {
            throw new IllegalStateException("远程接入状态目录不可用: " + properties.stateDirectory(), e);
        }
    }

    /**
     * 清掉旧凭证体系的文件。
     *
     * <p>它们已不被任何代码读取，但 {@code secret.json} 是旧的签名根密钥、{@code desktop-token}
     * 是一张可直接使用的凭证 —— 留在盘上只是无主的敏感文件，删掉比留着安全。
     * 删除失败不影响启动：新体系不依赖它们。</p>
     */
    private void removeLegacyFiles() {
        for (String name : LEGACY_FILES) {
            Path file = properties.stateDirectory().resolve(name);
            if (!Files.exists(file)) {
                continue;
            }
            try {
                Files.delete(file);
                log.info("远程接入：已清理旧凭证体系的遗留文件 {}", file);
            } catch (IOException e) {
                log.warn("远程接入：旧凭证文件清理失败，可手动删除 {} ({})", file, e.getMessage());
            }
        }
    }
}
