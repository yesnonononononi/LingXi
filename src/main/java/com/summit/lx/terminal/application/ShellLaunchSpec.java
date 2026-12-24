package com.summit.lx.terminal.application;

import com.summit.lx.terminal.domain.model.ShellDescriptor;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Shell 启动参数、UTF-8 编码环境与工作目录规整。
 *
 * <p>终端管道与前端 xterm 均以 UTF-8 传输与解码，若 Windows 子进程仍停在 936（GBK）代码页
 * 或 POSIX locale 为 {@code C}，中文输出会出现乱码。这里同时在环境变量与启动脚本两处收口。</p>
 */
public final class ShellLaunchSpec {

    /** 缺省补齐的 UTF-8 locale。 */
    public static final String UTF8_LOCALE = "C.UTF-8";

    /** PowerShell 起步脚本：统一控制台输出编码、管道编码与会话代码页为 UTF-8。 */
    public static final String POWERSHELL_UTF8_SCRIPT = String.join("; ",
            "[Console]::OutputEncoding=[System.Text.Encoding]::UTF8",
            "$OutputEncoding=[System.Text.Encoding]::UTF8",
            "chcp 65001 > $null"
    );

    private ShellLaunchSpec() {
    }

    /**
     * 构造子进程环境变量。
     *
     * <p>补充 {@code TERM} / {@code COLORTERM}；仅当用户未配置 {@code LANG} 与 {@code LC_ALL} 时
     * 补齐 {@code LANG=C.UTF-8}，避免覆盖用户显式指定的 locale。</p>
     */
    public static Map<String, String> buildEnvironment(Map<String, String> baseEnv) {
        Map<String, String> env = new LinkedHashMap<>();
        if (baseEnv != null) {
            env.putAll(baseEnv);
        }
        env.putIfAbsent("TERM", "xterm-256color");
        env.putIfAbsent("COLORTERM", "truecolor");
        boolean hasLang = isNonBlank(env.get("LANG"));
        boolean hasLcAll = isNonBlank(env.get("LC_ALL"));
        if (!hasLang && !hasLcAll) {
            env.put("LANG", UTF8_LOCALE);
        }
        return env;
    }

    /**
     * 按 Shell 类型构造完整启动命令行（首项为绝对可执行文件路径）。
     *
     * @param shell 目标 Shell 描述
     * @return 传给 PTY 的命令行数组
     */
    public static String[] buildCommand(ShellDescriptor shell) {
        if ("cmd".equals(shell.kind())) {
            return new String[]{shell.path(), "/K", "chcp 65001>nul"};
        }
        if ("pwsh".equals(shell.kind()) || "powershell".equals(shell.kind())) {
            return new String[]{shell.path(), "-NoLogo", "-NoExit", "-Command", POWERSHELL_UTF8_SCRIPT};
        }
        return new String[]{shell.path()};
    }

    /**
     * 解析启动工作目录：合法且存在的目录直接采用，否则回落用户家目录。
     *
     * @param requestedCwd 请求的工作目录
     * @return 可用的绝对目录路径
     */
    public static String resolveWorkingDirectory(String requestedCwd) {
        if (isNonBlank(requestedCwd)) {
            try {
                Path candidate = Path.of(requestedCwd.trim());
                if (Files.isDirectory(candidate)) {
                    return candidate.toAbsolutePath().normalize().toString();
                }
            } catch (RuntimeException ignored) {
                // 目录无效或不可访问时回落默认目录，不阻断终端开启。
            }
        }
        String userHome = System.getProperty("user.home");
        if (isNonBlank(userHome)) {
            return userHome;
        }
        return System.getProperty("user.dir", ".");
    }

    private static boolean isNonBlank(String value) {
        return value != null && !value.isBlank();
    }
}
