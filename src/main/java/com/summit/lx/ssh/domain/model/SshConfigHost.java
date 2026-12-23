package com.summit.lx.ssh.domain.model;

import java.util.List;

/**
 * ssh config 里一台可选的 Host。
 *
 * <p>{@code alias} 是 {@code Host} 行上的字面别名（界面上列出的就是它），其余字段是按 OpenSSH
 * 「首个取到的值生效」规则算出的生效值：{@code hostName} 缺省回退别名，{@code port} 缺省 22；
 * {@code user} 为 {@code null} 表示配置没指定用户，{@code proxyJump} 为 {@code null} 表示没配跳板机，
 * 都交给下游按缺省规则处理。</p>
 */
public record SshConfigHost(
        String alias,
        String hostName,
        String user,
        int port,
        List<String> identityFiles,
        String proxyJump) {

    public SshTarget toTarget() {
        return new SshTarget(hostName, port, user, identityFiles, proxyJump);
    }
}
