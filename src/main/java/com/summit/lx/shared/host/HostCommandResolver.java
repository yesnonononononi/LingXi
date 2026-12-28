package com.summit.lx.shared.host;

import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * 宿主命令解析器：把配置里写的命令名沿 {@code PATH} 解析成本机上真实的可执行文件。
 *
 * <p>「这台机器上有没有装某个 CLI」在两处都要回答：设置页的本机扫描要列出可添加的 Agent，
 * 拉起子进程时 {@code StdioAcpClient} 要判断命令是裸跑还是经 {@code cmd.exe /c} 包装。
 * 两处必须共用同一套规则，否则会出现「扫描说装了、实际拉不起来」。</p>
 *
 * <p>视野边界：解析依据是当前进程继承到的 {@code PATH}，不等同于用户登录 shell 的 PATH。
 * 从图形界面启动时（例如 macOS Finder）{@code /opt/homebrew/bin}、nvm 目录都不在视野内。</p>
 */
public final class HostCommandResolver {

    /** Windows 上按扩展名探测的可执行文件后缀，顺序即优先级：原生可执行优先于脚本包装。 */
    private static final List<String> WINDOWS_EXTENSIONS = List.of(".exe", ".cmd", ".bat");

    private final boolean windows;
    private final Map<String, String> environment;

    private HostCommandResolver(boolean windows, Map<String, String> environment) {
        this.windows = windows;
        this.environment = environment == null ? Map.of() : Map.copyOf(environment);
    }

    /** 生产装配：按当前进程的操作系统判定与 {@code PATH} 解析。 */
    public static HostCommandResolver ofProcess() {
        return new HostCommandResolver(isWindowsOs(), System.getenv());
    }

    /**
     * 显式装配：由调用方给出平台判定与 {@code PATH} 来源。
     *
     * @param windows     是否按 Windows 扩展名规则探测
     * @param environment 环境变量表，{@code PATH} 键大小写不敏感
     */
    public static HostCommandResolver of(boolean windows, Map<String, String> environment) {
        return new HostCommandResolver(windows, environment);
    }

    /** 本解析器是否按 Windows 规则工作。 */
    public boolean isWindows() {
        return windows;
    }

    /**
     * 沿 {@code PATH} 解析命令名。
     *
     * @param command 命令名（不含路径分隔符）；{@code null} 或空白视为未命中
     * @return 命中的可执行文件路径；未命中返回 {@link Optional#empty()}
     */
    public Optional<Path> resolve(String command) {
        if (command == null || command.isBlank()) {
            return Optional.empty();
        }
        for (Path directory : pathDirectories()) {
            Optional<Path> hit = locateInDirectory(directory, command);
            if (hit.isPresent()) {
                return hit;
            }
        }
        return Optional.empty();
    }

    /** 在单个 PATH 目录内探测命令：Windows 按扩展名，POSIX 要求常规文件且有执行位。 */
    private Optional<Path> locateInDirectory(Path directory, String command) {
        if (windows) {
            for (String extension : WINDOWS_EXTENSIONS) {
                Path candidate = directory.resolve(command + extension);
                if (Files.isRegularFile(candidate)) {
                    return Optional.of(candidate);
                }
            }
            return Optional.empty();
        }
        Path candidate = directory.resolve(command);
        return Files.isRegularFile(candidate) && Files.isExecutable(candidate)
                ? Optional.of(candidate)
                : Optional.empty();
    }

    /** 把 {@code PATH} 拆成目录列表：跳过空项与畸形项，不因单项异常放弃整体解析。 */
    private List<Path> pathDirectories() {
        String rawPath = readPathEnv();
        if (rawPath == null || rawPath.isBlank()) {
            return List.of();
        }
        String[] parts = rawPath.split(Pattern.quote(windows ? ";" : ":"));
        List<Path> directories = new ArrayList<>(parts.length);
        for (String part : parts) {
            String cleaned = stripQuotes(part);
            if (cleaned.isEmpty()) {
                continue;
            }
            try {
                directories.add(Path.of(cleaned));
            } catch (InvalidPathException ignored) {
                // 畸形 PATH 项（含非法字符等）直接跳过，继续解析后续目录。
            }
        }
        return directories;
    }

    /** 读取 {@code PATH}：先按字面量取，再大小写不敏感回退（Windows 上常见键名 {@code Path}）。 */
    private String readPathEnv() {
        String direct = environment.get("PATH");
        if (direct != null) {
            return direct;
        }
        for (Map.Entry<String, String> entry : environment.entrySet()) {
            if ("PATH".equalsIgnoreCase(entry.getKey())) {
                return entry.getValue();
            }
        }
        return null;
    }

    /**
     * 去掉一层成对双引号并裁剪空白。
     *
     * @param raw 原始取值（命令行、PATH 单项等）；{@code null} 归一为空串
     * @return 清洗后的字符串
     */
    public static String stripQuotes(String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.trim();
        if (trimmed.length() >= 2 && trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
            return trimmed.substring(1, trimmed.length() - 1).trim();
        }
        return trimmed;
    }

    /**
     * 把配置里写的命令串归一成可与内置规格比较的基名：去引号、取路径最后一段、转小写、
     * 去掉 Windows 可执行扩展名。
     *
     * @param rawCommand peer 配置中的 command 原值；{@code null} 或空白归一为空串
     * @return 归一后的命令基名
     */
    public static String normalizedCommandBase(String rawCommand) {
        if (rawCommand == null || rawCommand.isBlank()) {
            return "";
        }
        String trimmed = stripQuotes(rawCommand);
        int lastSeparator = Math.max(trimmed.lastIndexOf('/'), trimmed.lastIndexOf('\\'));
        String fileName = lastSeparator >= 0 ? trimmed.substring(lastSeparator + 1) : trimmed;
        String lower = fileName.toLowerCase(Locale.ROOT);
        for (String extension : WINDOWS_EXTENSIONS) {
            if (lower.endsWith(extension)) {
                return lower.substring(0, lower.length() - extension.length());
            }
        }
        return lower;
    }

    private static boolean isWindowsOs() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }
}
