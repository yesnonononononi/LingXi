package com.summit.lx.ssh.application;

import com.summit.lx.ssh.domain.model.RemoteDeployFailureCode;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 远端主机环境探测：一条只读命令的输出，解析成「能不能装、怎么装」。
 *
 * <p>探测命令把每一项写成 {@code 键=值} 一行，解析按行读；不要返回整段 {@code uname} 让人猜哪行是什么。</p>
 */
public final class RemotePlatformProbe {

    /** 一次把平台、libc、tar 与系统 Java 全问完，不装任何东西。 */
    public static final String COMMAND = "echo os=$(uname -s); echo arch=$(uname -m);"
            + " echo ldd=$(ldd --version 2>&1 | head -n 1);"
            + " echo tar=$(command -v tar 2>/dev/null);"
            + " echo java=$(java -version 2>&1 | head -n 1)";

    private static final Pattern JAVA_VERSION = Pattern.compile("version \"(\\d+)(?:\\.(\\d+))?");

    private RemotePlatformProbe() {
    }

    /**
     * 远端环境结论。
     *
     * @param os           {@code uname -s}，如 {@code Linux}
     * @param arch         {@code uname -m}，如 {@code x86_64}
     * @param platformKey  与后端 {@code PlatformId} 同一套词表的平台键；不支持时为空
     * @param libc         {@code glibc} / {@code musl} / {@code unknown}
     * @param hasTar       远端是否存在 {@code tar}
     * @param javaMajor    系统 Java 主版本；没有 {@code java} 时为空
     */
    public record Platform(String os, String arch, String platformKey, String libc, boolean hasTar,
                           Integer javaMajor) {

        /** 系统 Java 是否够用（后端与运行时镜像都按 21 起）。 */
        public boolean hasUsableJava() {
            return javaMajor != null && javaMajor >= 21;
        }
    }

    /** 解析探测命令输出；缺失的项按空串/无 Java 处理。 */
    public static Platform parse(String output) {
        String os = "";
        String arch = "";
        String ldd = "";
        boolean hasTar = false;
        Integer javaMajor = null;
        for (String line : output == null ? new String[0] : output.split("\\R")) {
            int eq = line.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String key = line.substring(0, eq).trim().toLowerCase(Locale.ROOT);
            String value = line.substring(eq + 1).trim();
            switch (key) {
                case "os" -> os = value;
                case "arch" -> arch = value;
                case "ldd" -> ldd = value;
                case "tar" -> hasTar = !value.isEmpty() && !value.contains("not found") && !value.contains("no tar");
                case "java" -> javaMajor = javaMajor(value);
                default -> {
                    // 远端 shell 的杂音（profile 输出等）与探测无关
                }
            }
        }
        return new Platform(os, arch, platformKey(os, arch), libcOf(ldd), hasTar, javaMajor);
    }

    /**
     * 给出能否继续部署的判据。
     *
     * @return 不满足时的失败码；一切就绪返回 {@code null}
     */
    public static RemoteDeployFailureCode evaluate(Platform platform) {
        if (platform.platformKey() == null) {
            return RemoteDeployFailureCode.UNSUPPORTED_PLATFORM;
        }
        if (!platform.hasTar()) {
            return RemoteDeployFailureCode.MISSING_TAR;
        }
        if ("musl".equals(platform.libc()) && !platform.hasUsableJava()) {
            // musl 上 glibc 运行时镜像跑不起来；只有系统 Java 21+ 才是可用路径
            return RemoteDeployFailureCode.UNSUPPORTED_LIBC;
        }
        return null;
    }

    /** 与后端 {@code PlatformId} 同一套平台键；不认识的组合给 {@code null}（表示不支持）。 */
    static String platformKey(String os, String arch) {
        String normalizedOs = os == null ? "" : os.trim();
        String normalizedArch = arch == null ? "" : arch.trim();
        if ("Linux".equals(normalizedOs)) {
            if ("x86_64".equals(normalizedArch) || "amd64".equals(normalizedArch)) {
                return "linux-x64";
            }
            if ("aarch64".equals(normalizedArch) || "arm64".equals(normalizedArch)) {
                return "linux-aarch64";
            }
        }
        if ("Darwin".equals(normalizedOs) && "arm64".equals(normalizedArch)) {
            return "osx-arm64";
        }
        return null;
    }

    private static String libcOf(String ldd) {
        String lower = ldd == null ? "" : ldd.toLowerCase(Locale.ROOT);
        if (lower.contains("musl")) {
            return "musl";
        }
        if (lower.contains("glibc") || lower.contains("gnu libc") || lower.contains("gnu c library")) {
            return "glibc";
        }
        return "unknown";
    }

    private static Integer javaMajor(String line) {
        Matcher matcher = JAVA_VERSION.matcher(line == null ? "" : line);
        if (!matcher.find()) {
            return null;
        }
        int major = Integer.parseInt(matcher.group(1));
        // "1.8.0_392" 的老写法：主版本是第二段
        if (major == 1 && matcher.group(2) != null) {
            return Integer.parseInt(matcher.group(2));
        }
        return major;
    }
}
