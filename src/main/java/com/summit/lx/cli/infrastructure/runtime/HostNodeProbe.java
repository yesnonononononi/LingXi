package com.summit.lx.cli.infrastructure.runtime;

import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 宿主 Node 探测：沿 PATH 执行 {@code node --version}，解析主版本并要求不低于 lx CLI 的 engines 口径（v20）。
 *
 * <p>探测会拉起一个子进程，因此结果按 {@link #CACHE_TTL_MS} 缓存，避免设置页反复刷新时重复 spawn。</p>
 */
@Component
public class HostNodeProbe {

    /** 与 packages/lx-cli 的 engines 声明保持一致。 */
    public static final int MIN_MAJOR = 20;
    private static final long PROBE_TIMEOUT_SECONDS = 5L;
    private static final long CACHE_TTL_MS = 15_000L;
    private static final Pattern VERSION_PATTERN = Pattern.compile("^v?(\\d+)\\.(\\d+)\\.(\\d+)");

    private final AtomicReference<CachedProbe> cache = new AtomicReference<>();

    /** 探测结果：{@code available} 为真时宿主 node 可直接充当 lx CLI 的运行时。 */
    public record HostNode(boolean available, String version, String reason) {
    }

    private record CachedProbe(HostNode node, long expiresAtMillis) {
    }

    /** 探测宿主 node（带缓存）。 */
    public HostNode probe() {
        long now = System.currentTimeMillis();
        CachedProbe cached = cache.get();
        if (cached != null && cached.expiresAtMillis() > now) {
            return cached.node();
        }
        HostNode detected = detect();
        cache.set(new CachedProbe(detected, now + CACHE_TTL_MS));
        return detected;
    }

    private HostNode detect() {
        Process process;
        try {
            process = new ProcessBuilder("node", "--version").redirectErrorStream(true).start();
        } catch (IOException notFound) {
            return new HostNode(false, null, "未检测到宿主 node（PATH 中没有 node）");
        }
        try {
            if (!process.waitFor(PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return new HostNode(false, null, "宿主 node --version 超时");
            }
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
            if (process.exitValue() != 0) {
                return new HostNode(false, null, output.isBlank() ? "宿主 node 无法运行" : output);
            }
            return parseVersion(output);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return new HostNode(false, null, "宿主 node 探测被中断");
        } catch (IOException failure) {
            return new HostNode(false, null, "宿主 node 探测失败: " + failure.getMessage());
        }
    }

    private HostNode parseVersion(String output) {
        String firstLine = output.lines().findFirst().orElse("").trim();
        Matcher matcher = VERSION_PATTERN.matcher(firstLine);
        if (!matcher.find()) {
            return new HostNode(false, null, "无法解析宿主 node 版本输出: " + firstLine);
        }
        int major = Integer.parseInt(matcher.group(1));
        if (major < MIN_MAJOR) {
            return new HostNode(false, firstLine, "宿主 node 版本过低（需要 v" + MIN_MAJOR + " 及以上）");
        }
        return new HostNode(true, firstLine, null);
    }
}
