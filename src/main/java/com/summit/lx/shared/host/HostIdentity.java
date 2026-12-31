package com.summit.lx.shared.host;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 本机身份：操作系统实例的稳定标识。
 *
 * <p>它回答的是「后端与客户端是不是同一台机器」。IP、回环地址、hostname 全都是启发式 ——
 * 隧道把远端后端映射到 {@code localhost:8088} 时会一并判错，因此只认两端各自算出、
 * 可以直接比较的机器标识。客户端 {@code identity.rs} 用同样的来源与同样的后缀算法，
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
    private static final long COMMAND_TIMEOUT_MILLIS = 5000;
    /** ioreg 的取值规则，与客户端 {@code identity.rs} 的正则逐字一致。 */
    private static final Pattern MAC_PLATFORM_UUID = Pattern.compile("\"IOPlatformUUID\"\\s*=\\s*\"([^\"]+)\"");
    /** reg query 的取值规则：键名后跟类型 `REG_SZ`，再跟真正的 GUID。 */
    private static final Pattern MACHINE_GUID = Pattern.compile("MachineGuid\\s+REG_SZ\\s+(\\S+)");

    /** 命令执行器与平台名：生产取系统真值，测试注入固定输出（其它平台的命令本机无法执行）。 */
    private final Function<String[], String> commandRunner;
    private final String osName;

    /** 三态缓存：null = 还没算过；{@link #UNKNOWN} = 算过但没有；其余为真实值。 */
    private volatile String cached;
    private static final String UNKNOWN = "";

    /** 显式 {@code @Autowired}：类里还有一个注入固定输出的测试构造器，不给注解时 Spring 会去找无参构造器。 */
    @Autowired
    public HostIdentity(HostProcessRunner processRunner) {
        this(command -> execute(processRunner, command, COMMAND_TIMEOUT_MILLIS), System.getProperty("os.name", ""));
    }

    private HostIdentity(Function<String[], String> commandRunner, String osName) {
        this.commandRunner = commandRunner;
        this.osName = osName.toLowerCase(Locale.ROOT);
    }

    /** 测试入口：注入固定命令输出与平台名，绕开真实系统命令。 */
    static HostIdentity withCommandRunner(Function<String[], String> commandRunner, String osName) {
        return new HostIdentity(commandRunner, osName);
    }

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
        if (osName.contains("win")) {
            return extractWindowsGuid(commandRunner.apply(
                    new String[]{"reg", "query", "HKLM\\SOFTWARE\\Microsoft\\Cryptography", "/v", "MachineGuid"}));
        }
        if (osName.contains("mac")) {
            return extractPlatformUuid(commandRunner.apply(
                    new String[]{"ioreg", "-rd1", "-c", "IOPlatformExpertDevice"}));
        }
        return linuxMachineId();
    }

    /**
     * 从 {@code reg query} 输出里取出 {@code MachineGuid}。
     *
     * @param output 命令输出；为 {@code null} 时返回 {@code null}
     * @return GUID 原文；没有该键时返回 {@code null}
     */
    static String extractWindowsGuid(String output) {
        if (output == null) {
            return null;
        }
        Matcher matcher = MACHINE_GUID.matcher(output);
        return matcher.find() ? matcher.group(1) : null;
    }

    /**
     * 从 {@code ioreg} 输出里取出 {@code IOPlatformUUID}。
     *
     * <p>输出形如 {@code "IOPlatformUUID" = "9F4C8B2B-…"}：键名与取值各用一对引号。
     * 若按键名下标取「第一个引号到第二个引号」，拿到的是键名与取值之间的 {@code " = "}，
     * macOS 侧于是算出一个固定的假标识，与客户端永远不等 —— 不止选目录，连本地文件预览
     * 也会被一并判成云端。故按「键 = 值」整段匹配，只取第二对引号里的内容。</p>
     *
     * @param output 命令输出；为 {@code null} 时返回 {@code null}
     * @return UUID 原文；没有该键时返回 {@code null}
     */
    static String extractPlatformUuid(String output) {
        if (output == null) {
            return null;
        }
        Matcher matcher = MAC_PLATFORM_UUID.matcher(output);
        if (!matcher.find()) {
            return null;
        }
        String value = matcher.group(1).trim();
        return value.isEmpty() ? null : value;
    }

    private String linuxMachineId() {
        return firstMachineIdFile(new String[]{"/etc/machine-id", "/var/lib/dbus/machine-id"});
    }

    /**
     * 按候选顺序读第一个非空的机器标识文件（不同发行版二者取其一）。
     *
     * @param candidates 候选路径，按优先级排列
     * @return 文件内容 {@code trim()} 后的值；全都不可读时返回 {@code null}
     */
    static String firstMachineIdFile(String[] candidates) {
        for (String candidate : candidates) {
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

    /**
     * 带超时的命令执行（超时独立传入，好让超时行为本身可以被验证）。
     *
     * <p>经宿主进程端口执行：实现把命令交给框架进程层，输出流式读完（不会因子进程把管道填满而卡住），
     * 超时后连同子进程树一起停掉，两个流合并成一份文本。</p>
     *
     * @param processRunner 宿主进程端口
     * @param command       命令与参数
     * @param timeoutMillis 等退出的时长
     * @return stdout 全文；超时、中断、启动失败或非零退出返回 {@code null}
     */
    static String execute(HostProcessRunner processRunner, String[] command, long timeoutMillis) {
        HostProcessRequest request = HostProcessRequest.of(List.of(command), Duration.ofMillis(timeoutMillis));
        try {
            HostProcessResult result = processRunner.run(request);
            if (result.timedOut()) {
                log.debug("读取机器标识超时: {}", String.join(" ", command));
                return null;
            }
            return result.isSuccess() ? result.output() : null;
        } catch (IOException error) {
            log.debug("读取机器标识的命令不可用: {}, {}", String.join(" ", command), error.getMessage());
            return null;
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            log.debug("读取机器标识被中断: {}", String.join(" ", command));
            return null;
        }
    }

    /**
     * 机器标识的对外形态：原始值 {@code trim()} 后 SHA-256，取前 16 位小写十六进制。
     *
     * <p>客户端 {@code identity.rs#fingerprint} 用同一算法，固定向量由两侧测试同时锁住 ——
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
