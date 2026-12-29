package com.summit.lx.shared.platform;

import java.util.Locale;

/**
 * 当前运行环境的平台标识：用于匹配各类清单（{@code speech-models.json}、{@code node-runtime.json}、{@code git-runtime.json}）中的预编译制品。
 */
public final class PlatformId {

    private PlatformId() {
    }

    /** 返回归一化平台标识（如 {@code win-x64} / {@code osx-arm64} / {@code linux-x64}）。 */
    public static String currentId() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
        String normalizedOs;
        if (os.contains("win")) {
            normalizedOs = "win";
        } else if (os.contains("mac") || os.contains("darwin")) {
            normalizedOs = "osx";
        } else if (os.contains("linux")) {
            normalizedOs = "linux";
        } else {
            normalizedOs = os.replaceAll("[^a-z0-9]+", "-");
        }
        String normalizedArch;
        if (arch.equals("amd64") || arch.equals("x86_64") || arch.equals("x64")) {
            normalizedArch = "x64";
        } else if (arch.equals("aarch64") || arch.equals("arm64")) {
            normalizedArch = "osx".equals(normalizedOs) ? "arm64" : "aarch64";
        } else {
            normalizedArch = arch.replaceAll("[^a-z0-9]+", "-");
        }
        return normalizedOs + "-" + normalizedArch;
    }

    /** 当前操作系统是否为 Windows。 */
    public static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    /** 当前操作系统是否为 macOS。 */
    public static boolean isMac() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        return os.contains("mac") || os.contains("darwin");
    }

    /** 当前操作系统是否为 Linux。 */
    public static boolean isLinux() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("linux");
    }
}
