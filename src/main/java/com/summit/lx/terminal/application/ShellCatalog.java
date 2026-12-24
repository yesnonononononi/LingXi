package com.summit.lx.terminal.application;

import com.summit.lx.terminal.domain.model.ShellDescriptor;
import com.summit.lx.terminal.domain.model.TerminalErrorCode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;

/**
 * 本机 Shell 白名单目录。
 *
 * <p>严格只探测固定绝对路径，<b>禁止走 {@code PATH} 查找</b>：终端以用户本机权限运行，
 * 避免命中工作目录或被污染 {@code PATH} 中的同名可执行文件。</p>
 */
@Component
public class ShellCatalog {

    private final String platform;
    private final Map<String, String> environment;
    private final Predicate<String> executableProbe;

    @Autowired
    public ShellCatalog() {
        this(detectPlatform(), System.getenv(), ShellCatalog::isRegularExecutable);
    }

    ShellCatalog(String platform, Map<String, String> environment, Predicate<String> executableProbe) {
        this.platform = platform;
        this.environment = environment == null ? Map.of() : environment;
        this.executableProbe = executableProbe;
    }

    /** 当前后端宿主机平台名：{@code windows} / {@code macos} / {@code linux}。 */
    public String platformName() {
        return platform;
    }

    /** 列出所有候选 Shell 及其当前可用状态。 */
    public List<ShellDescriptor> listShells() {
        if ("windows".equals(platform)) {
            return windowsCandidates();
        }
        return posixCandidates();
    }

    /** 返回默认优先选用的可用 Shell 类型；若全部不可用返回空串。 */
    public String defaultShellKind() {
        return listShells().stream()
                .filter(ShellDescriptor::available)
                .map(ShellDescriptor::kind)
                .findFirst()
                .orElse("");
    }

    /**
     * 按用户请求的 kind 解析可执行 Shell。
     *
     * @param requestedKind 请求的 Shell 类型标识；为空时取默认可用项
     * @return 可用的 Shell 描述
     * @throws TerminalOperationException 未找到或不可用（携带 {@link TerminalErrorCode#SHELL_NOT_FOUND}）
     */
    public ShellDescriptor resolveShell(String requestedKind) {
        List<ShellDescriptor> candidates = listShells();
        String kind = requestedKind == null ? "" : requestedKind.trim();
        ShellDescriptor selected;
        if (kind.isEmpty()) {
            selected = candidates.stream()
                    .filter(ShellDescriptor::available)
                    .findFirst()
                    .orElse(candidates.isEmpty() ? null : candidates.getFirst());
        } else {
            selected = candidates.stream()
                    .filter(item -> item.kind().equals(kind))
                    .findFirst()
                    .orElse(null);
        }
        if (selected == null) {
            throw new TerminalOperationException(TerminalErrorCode.SHELL_NOT_FOUND, "不支持的 Shell 类型：" + kind);
        }
        if (!selected.available()) {
            throw new TerminalOperationException(TerminalErrorCode.SHELL_NOT_FOUND,
                    "找不到 " + selected.label() + "：" + selected.path());
        }
        return selected;
    }

    private List<ShellDescriptor> windowsCandidates() {
        String programFiles = envOrDefault("ProgramFiles", "C:\\Program Files");
        String systemRoot = envOrDefault("SystemRoot", "C:\\Windows");
        String comspec = envOrDefault("COMSPEC", Path.of(systemRoot, "System32", "cmd.exe").toString());
        List<ShellDescriptor> result = new ArrayList<>(3);
        result.add(candidate("pwsh", "PowerShell 7",
                Path.of(programFiles, "PowerShell", "7", "pwsh.exe").toString()));
        result.add(candidate("powershell", "Windows PowerShell",
                Path.of(systemRoot, "System32", "WindowsPowerShell", "v1.0", "powershell.exe").toString()));
        result.add(candidate("cmd", "命令提示符", comspec));
        return result;
    }

    private List<ShellDescriptor> posixCandidates() {
        Map<String, ShellDescriptor> byKind = new LinkedHashMap<>();
        registerPosixCandidate(byKind, "zsh", "Zsh", List.of("/bin/zsh", "/usr/bin/zsh"));
        registerPosixCandidate(byKind, "bash", "Bash", List.of("/bin/bash", "/usr/bin/bash"));
        registerPosixCandidate(byKind, "sh", "Shell", List.of("/bin/sh"));
        return List.copyOf(byKind.values());
    }

    private void registerPosixCandidate(Map<String, ShellDescriptor> target,
                                        String kind, String label, List<String> paths) {
        String chosen = paths.getFirst();
        boolean available = false;
        for (String candidate : paths) {
            if (executableProbe.test(candidate)) {
                chosen = candidate;
                available = true;
                break;
            }
        }
        target.put(kind, new ShellDescriptor(kind, label, chosen, available));
    }

    private ShellDescriptor candidate(String kind, String label, String absolutePath) {
        return new ShellDescriptor(kind, label, absolutePath, executableProbe.test(absolutePath));
    }

    private String envOrDefault(String name, String fallback) {
        String direct = environment.get(name);
        if (direct != null && !direct.isBlank()) {
            return direct;
        }
        for (Map.Entry<String, String> entry : environment.entrySet()) {
            if (name.equalsIgnoreCase(entry.getKey()) && entry.getValue() != null && !entry.getValue().isBlank()) {
                return entry.getValue();
            }
        }
        return fallback;
    }

    private static String detectPlatform() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("win")) {
            return "windows";
        }
        if (os.contains("mac") || os.contains("darwin")) {
            return "macos";
        }
        return "linux";
    }

    private static boolean isRegularExecutable(String rawPath) {
        if (rawPath == null || rawPath.isBlank()) {
            return false;
        }
        try {
            Path path = Path.of(rawPath);
            return path.isAbsolute() && Files.isRegularFile(path) && Files.isExecutable(path);
        } catch (RuntimeException e) {
            return false;
        }
    }
}
