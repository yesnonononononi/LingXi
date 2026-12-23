package com.summit.lx.ssh.domain.model;

/**
 * SSH 端口规则：范围与文案只在这里定义一处，ssh config 解析与手输目标解析共用。
 */
public final class SshPort {

    public static final int DEFAULT = 22;
    private static final int MAX = 65535;

    private SshPort() {
    }

    /**
     * 解析端口文本。
     *
     * @param raw     端口文本，{@code null} 或空串按 {@link #DEFAULT} 处理
     * @param subject 出错文案的主语，例如 {@code Host alt} 或 {@code SSH 目标}
     * @throws IllegalArgumentException 非数字或超出 1..65535
     */
    public static int parse(String raw, String subject) {
        if (raw == null || raw.isEmpty()) {
            return DEFAULT;
        }
        int port;
        try {
            port = Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(subject + ": Port 不是数字 " + raw, e);
        }
        if (port < 1 || port > MAX) {
            throw new IllegalArgumentException(subject + ": Port 超出范围 " + raw);
        }
        return port;
    }
}
