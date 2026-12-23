package com.summit.lx.ssh.domain.model;

import java.util.List;

/**
 * 一次 SSH 探测的目标：解析后的 host / port / user，以及配置里带的私钥与跳板机。
 *
 * <p>{@code user} 为 {@code null} 表示没指定用户，{@code identityFiles} 为空表示没指定私钥，
 * 两者都由探测器按缺省规则补齐。</p>
 */
public record SshTarget(String host, int port, String user, List<String> identityFiles, String proxyJump) {

    private static final int DEFAULT_PORT = 22;
    private static final int MAX_PORT = 65535;

    /**
     * 解析手输目标 {@code [user@]host[:port]}；IPv6 地址写在方括号里，如 {@code [::1]:2222}。
     *
     * @throws IllegalArgumentException 目标为空、括号不匹配或端口非法
     */
    public static SshTarget parse(String raw) {
        String text = raw == null ? "" : raw.trim();
        if (text.isEmpty()) {
            throw new IllegalArgumentException("SSH 目标不能为空");
        }
        String user = null;
        int at = text.lastIndexOf('@');
        if (at >= 0) {
            user = text.substring(0, at).trim();
            if (user.isEmpty()) {
                throw new IllegalArgumentException("SSH 目标缺少用户名: " + raw);
            }
            text = text.substring(at + 1).trim();
        }
        String host;
        String portText = null;
        if (text.startsWith("[")) {
            int close = text.indexOf(']');
            if (close < 0) {
                throw new IllegalArgumentException("IPv6 地址缺少右括号: " + raw);
            }
            host = text.substring(1, close);
            String rest = text.substring(close + 1);
            if (!rest.isEmpty()) {
                if (!rest.startsWith(":")) {
                    throw new IllegalArgumentException("IPv6 地址后的端口写法非法: " + raw);
                }
                portText = rest.substring(1);
            }
        } else {
            int colon = text.indexOf(':');
            // 多个冒号说明是裸 IPv6（::1），按主机名处理，不拆端口
            if (colon >= 0 && text.indexOf(':', colon + 1) < 0) {
                host = text.substring(0, colon);
                portText = text.substring(colon + 1);
            } else {
                host = text;
            }
        }
        if (host.isEmpty()) {
            throw new IllegalArgumentException("SSH 目标缺少主机名: " + raw);
        }
        return new SshTarget(host, parsePort(portText, raw), user, List.of(), null);
    }

    private static int parsePort(String raw, String target) {
        if (raw == null || raw.isEmpty()) {
            return DEFAULT_PORT;
        }
        int port;
        try {
            port = Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("SSH 目标端口不是数字: " + target, e);
        }
        if (port < 1 || port > MAX_PORT) {
            throw new IllegalArgumentException("SSH 目标端口超出范围: " + target);
        }
        return port;
    }
}
