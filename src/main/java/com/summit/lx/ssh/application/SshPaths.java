package com.summit.lx.ssh.application;

import java.nio.file.Path;

/**
 * SSH 相关默认路径与 {@code ~} 展开。
 *
 * <p>默认 config 与 known_hosts 的落点只在这里定义一处，解析器与探测器共用同一份口径。
 * 只认用户级 {@code ~/.ssh/known_hosts}：系统级 {@code /etc/ssh/ssh_known_hosts} 与
 * {@code known_hosts2} 不在覆盖范围，那些主机会被判为指纹未知。</p>
 */
public final class SshPaths {

    private SshPaths() {
    }

    /** 展开用户主目录：配置里只会出现 {@code ~} 与 {@code ~/...} 两种写法。 */
    public static String expandHome(String raw) {
        String trimmed = raw.trim();
        if (trimmed.equals("~")) {
            return userHome();
        }
        if (trimmed.startsWith("~/") || trimmed.startsWith("~\\")) {
            return Path.of(userHome(), trimmed.substring(2)).toString();
        }
        return trimmed;
    }

    public static Path defaultConfigFile() {
        return Path.of(userHome(), ".ssh", "config");
    }

    public static Path defaultKnownHostsFile() {
        return Path.of(userHome(), ".ssh", "known_hosts");
    }

    public static Path sshDirectory() {
        return Path.of(userHome(), ".ssh");
    }

    private static String userHome() {
        return System.getProperty("user.home");
    }
}
