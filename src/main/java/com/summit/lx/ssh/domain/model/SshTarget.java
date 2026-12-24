package com.summit.lx.ssh.domain.model;

import java.util.List;

/**
 * 一次 SSH 探测的目标：解析后的 host / port / user，以及配置里带的私钥与跳板机。
 *
 * <p>{@code user} 为 {@code null} 表示没指定用户，{@code identityFiles} 为空表示没指定私钥，
 * 两者都由探测器按缺省规则补齐。</p>
 */
public record SshTarget(String host, int port, String user, List<String> identityFiles, String proxyJump) {

    /**
     * 解析手输目标 {@code [user@]host[:port]}；IPv6 地址写在方括号里，如 {@code [::1]:2222}。
     *
     * @throws IllegalArgumentException 目标为空、括号不匹配、端口缺失或非法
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
            if (colon >= 0 && text.indexOf(':', colon + 1) < 0) {
                host = text.substring(0, colon);
                portText = text.substring(colon + 1);
            } else if (colon >= 0 && !looksLikeIpv6(text)) {
                throw new IllegalArgumentException("SSH 目标出现多个冒号，IPv6 请写成 [地址]:端口: " + raw);
            } else {
                host = text;
            }
        }
        if (host.isEmpty()) {
            throw new IllegalArgumentException("SSH 目标缺少主机名: " + raw);
        }
        if (host.chars().anyMatch(Character::isWhitespace)) {
            throw new IllegalArgumentException("SSH 目标主机名不能包含空白: " + raw);
        }
        if (portText != null && portText.isEmpty()) {
            throw new IllegalArgumentException("SSH 目标端口缺失: " + raw);
        }
        return new SshTarget(host, SshPort.parse(portText, "SSH 目标"), user, List.of(), null);
    }

    /** 裸 IPv6 的特征：仅含十六进制、冒号、点号及可选非空 {@code %zone}，且满足缩写、八段或 IPv4 映射格式。 */
    private static boolean looksLikeIpv6(String text) {
        int zone = text.indexOf('%');
        String addr = zone >= 0 ? text.substring(0, zone) : text;
        if (zone >= 0 && zone == text.length() - 1) {
            return false;
        }
        int colons = 0;
        boolean hasDot = false;
        for (int i = 0; i < addr.length(); i++) {
            char c = addr.charAt(i);
            if (c == ':') {
                colons++;
            } else if (c == '.') {
                hasDot = true;
            } else if (!isHexDigit(c)) {
                return false;
            }
        }
        return addr.contains("::") || colons == 7 || (hasDot && colons == 6);
    }

    private static boolean isHexDigit(char c) {
        return (c >= '0' && c <= '9')
                || (c >= 'a' && c <= 'f')
                || (c >= 'A' && c <= 'F');
    }
}
