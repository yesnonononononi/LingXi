package com.summit.dp.remote.application;

import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Base64;

import lombok.extern.slf4j.Slf4j;

/**
 * HMAC 签名密钥的落盘与读取。
 *
 * <p>密钥必须每台机器独立，且跨重启保持稳定 —— 用常量密钥（模板里的默认值）等于全网共用一把钥匙，
 * 任何拿到源码的人都能伪造 token；每次启动随机又会让桌面端刚拿到的 token 全部作废。</p>
 *
 * <p><b>文件损坏时的出口</b>：重新生成。代价是所有已签发 token 失效，桌面端下次启动会拿到新 token
 * 自动恢复，手机端需要重新配对 —— 这是可执行的恢复路径，不是静默吞错。</p>
 */
@Slf4j
@Component
public class RemoteSecretStore {

    private static final String FILE_NAME = "secret.json";
    /** HS256 要求至少 256 bit；固定 32 字节后 Base64 落盘。 */
    private static final int SECRET_BYTES = 32;

    private final Path file;
    private final ObjectMapper objectMapper;
    private final SecureRandom random = new SecureRandom();

    private volatile String cached;

    public RemoteSecretStore(RemoteAccessProperties properties, ObjectMapper objectMapper) {
        this.file = properties.stateDirectory().resolve(FILE_NAME);
        this.objectMapper = objectMapper;
    }

    /** 返回用于签名与验签的密钥原文；首次访问时从磁盘加载，缺失或损坏则重新生成并落盘。 */
    public String secret() {
        String current = cached;
        if (current != null) {
            return current;
        }
        synchronized (this) {
            if (cached == null) {
                cached = loadOrCreate();
            }
            return cached;
        }
    }

    private String loadOrCreate() {
        if (Files.isRegularFile(file)) {
            try {
                SecretFile loaded = objectMapper.readValue(Files.readString(file, StandardCharsets.UTF_8),
                        SecretFile.class);
                if (loaded.secret() != null && loaded.secret().getBytes(StandardCharsets.UTF_8).length >= SECRET_BYTES) {
                    return loaded.secret();
                }
                log.warn("远程接入密钥文件内容不合法，将重新生成: {}", file);
            } catch (IOException e) {
                log.warn("远程接入密钥文件读取失败，将重新生成: {} ({})", file, e.getMessage());
            }
        }
        String generated = generate();
        write(generated);
        /*
         * 生成新密钥意味着所有已签发 token 立即失效：手机端下一次请求会收到 401，
         * 必须重新配对。这条日志是排查「手机突然要求重新配对」的唯一线索，
         * 因此固定为 WARN 并写明原因与影响，不能降级成 debug。
         */
        log.warn("远程接入密钥已重新生成，此前签发的所有设备 token 将失效，需重新配对: {}", file);
        return generated;
    }

    private String generate() {
        byte[] bytes = new byte[SECRET_BYTES];
        random.nextBytes(bytes);
        return Base64.getEncoder().encodeToString(bytes);
    }

    private void write(String secret) {
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, objectMapper.writeValueAsString(new SecretFile(secret)), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("远程接入密钥落盘失败: " + file, e);
        }
    }

    private record SecretFile(String secret) {
    }
}
