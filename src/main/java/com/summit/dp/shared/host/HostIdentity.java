package com.summit.dp.shared.host;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.concurrent.TimeUnit;

/**
 * 本机身份：操作系统实例的稳定标识。
 *
 * <p>它回答的是「后端与客户端是不是同一台机器」。IP、回环地址、hostname 全都是启发式 ——
 * 隧道把远端后端映射到 {@code localhost:8088} 时会一并判错，因此只认两端各自算出、
 * 可以直接比较的机器标识。客户端 {@code host-identity.cjs} 用同样的来源与同样的后缀算法，
 * 两边算出同一个值即为同机。</p>
 *
 * <p>取值来源按平台固定：Windows 注册表 {@code MachineGuid}、Linux {@code /etc/machine-id}、
 * macOS {@code IOPlatformUUID}。原始值先 {@code trim()} 再 SHA-256，只对外暴露前 16 位十六进制：
 * 调用方只需相等比较，没有理由让原始 GUID 上网。</p>
 *
 * <p>取不到时返回 {@code null}（未知）。调用方据此降级为「云端模式」—— 宁可多一步浏览，
 * 也不能拿客户端路径去糊另一台机器的后端。</p>
 */
@Slf4j
@Component
public class HostIdentity {

    /** 暴露长度：16 位十六进制足以区分机器，又不至于成为可跨站追踪的原始标识。 */
    private static final int EXPOSED_HEX_LENGTH = 16;
    /** 读取机器标识的子进程超时：系统命令偶尔会卡在注册表锁或 IO 上，不能拖住首个请求。 */
    private static final long COMMAND_TIMEOUT_SECONDS = 5;

    /** 三态缓存：null = 还没算过；{@link #UNKNOWN} = 算过但没有；其余为真实值。 */
    private volatile String cached;
    private static final String UNKNOWN = "";

    /**
     * 本机标识。
     *
     * @return 16 位小写十六进制；本机无法取得时返回 {@code null}
     */
    public String id() {
        String current = cached;
        if (current != null) {
            return current.isEmpty() ? null : current;
        }
        synchronized (this) {
            if (cached == null) {
                cached = resolve().orElse(UNKNOWN);
            }
            return cached.isEmpty() ? null : cached;
        }
    }

    private java.util.Optional<String> resolve() {
        String raw = rawMachineId();
        if (raw == null || raw.isBlank()) {
            log.warn("无法取得本机机器标识，同机判定将降级为云端模式");
            return java.util.Optional.empty();
        }
        return java.util.Optional.of(fingerprint(raw));
    }

    /** 按平台读取原始机器标识；读不到返回 {@code null}。 */
    private String rawMachineId() {
        String os = System.getProperty("os.name", "").toLowerCase();
        if (os.contains("win")) {
            return windowsMachineGuid();
        }
        if (os.contains("mac")) {
            return macPlatformUuid();
        }
        return linuxMachineId();
    }

    private String windowsMachineGuid() {
        String output = run("reg", "query", "HKLM\\SOFTWARE\\Microsoft\\Cryptography", "/v", "MachineGuid");
        if (output == null) {
            return null;
        }
        // 形如：    MachineGuid    REG_SZ    3f2504e0-4f89-11d3-9a0c-0305e82c3301
        for (String line : output.split("\\R")) {
            String trimmed = line.trim();
            if (!trimmed.startsWith("MachineGuid")) {
                continue;
            }
            int index = trimmed.lastIndexOf("REG_SZ");
            if (index < 0) {
                continue;
            }
            String value = trimmed.substring(index + "REG_SZ".length()).trim();
            if (!value.isEmpty()) {
                return value;
            }
        }
        return null;
    }

    private String macPlatformUuid() {
        String output = run("ioreg", "-rd1", "-c", "IOPlatformExpertDevice");
        if (output == null) {
            return null;
        }
        for (String line : output.split("\\R")) {
            if (!line.contains("IOPlatformUUID")) {
                continue;
            }
            int start = line.indexOf('"', line.indexOf("IOPlatformUUID"));
            int end = start < 0 ? -1 : line.indexOf('"', start + 1);
            if (start < 0 || end < 0) {
                continue;
            }
            String value = line.substring(start + 1, end).trim();
            if (!value.isEmpty()) {
                return value;
            }
        }
        return null;
    }

    private String linuxMachineId() {
        for (String candidate : new String[]{"/etc/machine-id", "/var/lib/dbus/machine-id"}) {
            Path path = Path.of(candidate);
            if (!Files.isRegularFile(path)) {
                continue;
            }
            try {
                String value = Files.readString(path, StandardCharsets.UTF_8).trim();
                if (!value.isEmpty()) {
                    return value;
                }
            } catch (IOException error) {
                log.debug("读取机器标识失败: {}, {}", path, error.getMessage());
            }
        }
        return null;
    }

    /** 执行一条只读系统命令并取回 stdout；失败、超时或非零退出都返回 {@code null}。 */
    private String run(String... command) {
        Process process = null;
        try {
            process = new ProcessBuilder(command).redirectErrorStream(true).start();
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (!process.waitFor(COMMAND_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                log.debug("读取机器标识超时: {}", String.join(" ", command));
                return null;
            }
            return process.exitValue() == 0 ? output : null;
        } catch (IOException error) {
            log.debug("读取机器标识的命令不可用: {}, {}", String.join(" ", command), error.getMessage());
            return null;
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            return null;
        } finally {
            if (process != null && process.isAlive()) {
                process.destroyForcibly();
            }
        }
    }

    /**
     * 机器标识的对外形态：原始值 {@code trim()} 后 SHA-256，取前 16 位小写十六进制。
     *
     * <p>客户端 {@code host-identity.cjs#fingerprint} 用同一算法，固定向量由两侧测试同时锁住 ——
     * 任何一侧改了归一化方式，同机判定就会静默失效。</p>
     */
    public static String fingerprint(String raw) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(raw.trim().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest).substring(0, EXPOSED_HEX_LENGTH);
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("JVM 不支持 SHA-256", error);
        }
    }
}
