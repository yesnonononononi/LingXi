package com.summit.dp.remote.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;

/**
 * 后端实例标识。
 *
 * <p>客户端按 instanceId 分目录保存凭证，而不是按地址：地址会变（端口调整、隧道重建、
 * 域名回收后再分配），一旦变了按地址索引的凭证就全部失联，用户看到的是「突然要求重新接入」。</p>
 *
 * <p>instanceId 同时被客户端记进「后端身份」里：同一地址换了 instanceId 说明这里已经不是
 * 当初那台后端，客户端必须停下来让用户确认，而不是悄悄连过去。</p>
 *
 * <p>令牌里的 {@code iss} 就是它：一台后端签出的令牌拿到另一台上验不过。</p>
 */
@Slf4j
@Component
public class RemoteInstance {

    private static final String FILE_NAME = "instance.json";
    private static final int ID_BYTES = 8;

    private final Path file;
    private final ObjectMapper objectMapper;
    private final SecureRandom random = new SecureRandom();

    private volatile String cached;

    public RemoteInstance(RemoteAccessProperties properties, ObjectMapper objectMapper) {
        this.file = properties.stateDirectory().resolve(FILE_NAME);
        this.objectMapper = objectMapper;
    }

    public String id() {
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
                InstanceFile loaded = objectMapper.readValue(Files.readString(file, StandardCharsets.UTF_8),
                        InstanceFile.class);
                if (loaded.instanceId() != null && !loaded.instanceId().isBlank()) {
                    return loaded.instanceId();
                }
                log.warn("实例标识文件内容为空，将重新生成: {}", file);
            } catch (IOException e) {
                log.warn("实例标识文件读取失败，将重新生成: {} ({})", file, e.getMessage());
            }
        }
        String generated = generate();
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, objectMapper.writeValueAsString(new InstanceFile(generated)),
                    StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("实例标识落盘失败: " + file, e);
        }
        log.info("远程接入：已生成后端实例标识 instanceId={}", generated);
        return generated;
    }

    private String generate() {
        byte[] bytes = new byte[ID_BYTES];
        random.nextBytes(bytes);
        StringBuilder id = new StringBuilder("inst-");
        for (byte value : bytes) {
            id.append(String.format("%02x", value));
        }
        return id.toString();
    }

    private record InstanceFile(String instanceId) {
    }
}
