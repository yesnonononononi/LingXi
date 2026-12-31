package com.summit.lx.git.infrastructure.process;

import com.summit.lx.shared.host.HostProcessRequest;
import com.summit.lx.shared.host.HostProcessResult;
import com.summit.lx.shared.host.HostProcessRunner;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 宿主 Git 探测：沿 PATH 执行 {@code git --version}，解析版本并要求不低于本模块依赖的最小版本。
 *
 * <p>探测只回答「宿主机自带的 git 能否直接承担版本控制」这一件事，设置页据此隐藏下载入口。
 * 真正拉起 git 时仍由 {@link GitExecutableResolver} 按「套件优先、系统 PATH 兜底」定位 ——
 * 那里每次调用都查磁盘实物且不 spawn 进程，故两处不共用判定。</p>
 *
 * <p>探测会拉起一个子进程，因此结果按 {@link #CACHE_TTL_MS} 缓存，避免设置页反复刷新时重复 spawn。</p>
 */
@Component
public class HostGitProbe {

    /** 本模块用到的最新命令特性是 2.23 的 {@code git switch}，最低版本取 2.30 留出余量。 */
    private static final int MIN_MAJOR = 2;
    private static final int MIN_MINOR = 30;

    private static final Duration PROBE_TIMEOUT = Duration.ofSeconds(5);
    private static final long CACHE_TTL_MS = 15_000L;
    /** 形如 {@code git version 2.56.1.windows.2}：前两段是版本号，其余平台后缀原样保留展示。 */
    private static final Pattern VERSION_PATTERN = Pattern.compile("^git version (\\d+)\\.(\\d+)(\\S*)");

    private final AtomicReference<CachedProbe> cache = new AtomicReference<>();
    private final HostProcessRunner processRunner;

    public HostGitProbe(HostProcessRunner processRunner) {
        this.processRunner = processRunner;
    }

    /** 探测结果：{@code available} 为真时宿主 git 可直接承担版本控制能力。 */
    public record HostGit(boolean available, String version, String reason) {
    }

    private record CachedProbe(HostGit git, long expiresAtMillis) {
    }

    /** 探测宿主 git（带缓存）。 */
    public HostGit probe() {
        long now = System.currentTimeMillis();
        CachedProbe cached = cache.get();
        if (cached != null && cached.expiresAtMillis() > now) {
            return cached.git();
        }
        HostGit detected = detect();
        cache.set(new CachedProbe(detected, now + CACHE_TTL_MS));
        return detected;
    }

    private HostGit detect() {
        HostProcessResult result;
        try {
            result = processRunner.run(HostProcessRequest.of(List.of("git", "--version"), PROBE_TIMEOUT));
        } catch (IOException notFound) {
            return new HostGit(false, null, "未检测到宿主 Git（PATH 中没有 git）");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return new HostGit(false, null, "宿主 Git 探测被中断");
        }
        if (result.timedOut()) {
            return new HostGit(false, null, "宿主 git --version 超时");
        }
        String output = result.output().trim();
        if (result.exitCode() != 0) {
            return new HostGit(false, null, output.isBlank() ? "宿主 git 无法运行" : output);
        }
        return parseVersion(output);
    }

    /** 解析 {@code git --version} 的首行输出，并判定版本是否达标。 */
    static HostGit parseVersion(String output) {
        String firstLine = output.lines().findFirst().orElse("").trim();
        Matcher matcher = VERSION_PATTERN.matcher(firstLine);
        if (!matcher.find()) {
            return new HostGit(false, null, "无法解析宿主 git 版本输出: " + firstLine);
        }
        int major = Integer.parseInt(matcher.group(1));
        int minor = Integer.parseInt(matcher.group(2));
        String version = major + "." + minor + matcher.group(3);
        if (major < MIN_MAJOR || (major == MIN_MAJOR && minor < MIN_MINOR)) {
            return new HostGit(false, version, "宿主 Git 版本过低（需要 " + MIN_MAJOR + "." + MIN_MINOR + " 及以上）");
        }
        return new HostGit(true, version, null);
    }
}
