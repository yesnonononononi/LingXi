package com.summit.lx.git.infrastructure.process;

import com.summit.lx.git.infrastructure.runtime.GitRuntimeManager;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.host.HostCommandResolver;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 定位 git 可执行文件。
 *
 * <p>优先使用 {@link GitRuntimeManager} 托管的套件，未安装时按配置回退到系统 PATH。
 * 每次调用都重新判定参考磁盘实物：套件刚下载完就应当立刻可用，因此不缓存解析结果。</p>
 */
@Component
public class GitExecutableResolver {

    /** 套件内的可执行文件候选，顺序即优先级：MinGit 的入口是 {@code cmd/git.exe}。 */
    private static final List<String> WINDOWS_ENTRIES =
            List.of("cmd/git.exe", "bin/git.exe", "ucrt64/bin/git.exe", "mingw64/bin/git.exe", "git.exe");
    private static final List<String> POSIX_ENTRIES = List.of("bin/git", "git");
    /** 套件内需要进入子进程 PATH 的目录：git 会拉起同目录的辅助程序与动态库。 */
    private static final List<String> RUNTIME_PATH_DIRS = List.of("", "cmd", "bin", "ucrt64/bin", "mingw64/bin");

    private final GitRuntimeManager runtimeManager;
    private final boolean systemFallback;

    public GitExecutableResolver(GitRuntimeManager runtimeManager,
                                 @Value("${lingxi.git.system-fallback:true}") boolean systemFallback) {
        this.runtimeManager = runtimeManager;
        this.systemFallback = systemFallback;
    }

    /**
     * 解析本次调用要用的 git。
     *
     * @return 可执行文件与需前置到 PATH 的目录
     * @throws ClientException 套件未安装且系统 PATH 上也没有 git
     */
    public ResolvedGit resolve() {
        Path runtimeDir = runtimeManager.runtimeDir();
        for (String entry : runtimeEntries()) {
            Path candidate = runtimeDir.resolve(entry);
            if (Files.isRegularFile(candidate)) {
                return new ResolvedGit(candidate, pathDirectories(runtimeDir));
            }
        }
        if (systemFallback) {
            Path system = HostCommandResolver.ofProcess().resolve("git").orElse(null);
            if (system != null) {
                return new ResolvedGit(system, List.of());
            }
        }
        throw new ClientException("未找到可用的 Git：请在「设置 → 插件扩展 → 版本控制」安装 Git 运行时，或在本机 PATH 中安装 git");
    }

    private List<String> runtimeEntries() {
        return HostCommandResolver.ofProcess().isWindows() ? WINDOWS_ENTRIES : POSIX_ENTRIES;
    }

    private List<Path> pathDirectories(Path runtimeDir) {
        List<Path> directories = new ArrayList<>();
        for (String entry : RUNTIME_PATH_DIRS) {
            Path directory = entry.isEmpty() ? runtimeDir : runtimeDir.resolve(entry);
            if (Files.isDirectory(directory)) {
                directories.add(directory);
            }
        }
        return directories;
    }

    /**
     * 一次解析的结果。
     *
     * @param executable   要启动的 git 可执行文件
     * @param pathPrefixes 需前置到子进程 PATH 的目录；系统 git 时为空
     */
    public record ResolvedGit(Path executable, List<Path> pathPrefixes) {
    }
}
