package com.summit.lx.ssh.application.port;

import com.summit.lx.ssh.domain.model.SshProbeResult;
import com.summit.lx.ssh.domain.model.SshTarget;

import java.nio.file.Path;

/** SSH 主机探测端口：实现负责 TCP 连通、SSH 握手（含 host key 校验）与公钥认证。 */
public interface SshHostProber {

    /**
     * 探测一台主机。
     *
     * <p>任何失败都作为 {@link SshProbeResult#failure()} 返回，不抛异常：探测级失败本身就是返回值，
     * 只有调用方入参不合法才由上层拦。</p>
     *
     * @param target         探测目标，{@code user} 已由调用方补齐
     * @param knownHostsFile known_hosts 文件路径，文件不存在时等同「没有记录」
     */
    SshProbeResult probe(SshTarget target, Path knownHostsFile);
}
