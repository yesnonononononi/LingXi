package com.summit.lx.ssh.application.port;

import com.summit.lx.ssh.domain.model.ConfigSyncMode;
import com.summit.lx.ssh.domain.model.RemoteDeployResult;
import com.summit.lx.ssh.domain.model.SshTarget;

import java.nio.file.Path;

/**
 * 远端后端部署的出口：按平台解析可部署后端产物，装到一台已认证的 SSH 主机上并跑到就绪。
 */
public interface SshRemoteDeployer {

    /**
     * 一次部署的完整参数。
     *
     * @param target         已解析的 SSH 目标（用户必须可登录且是安装目录的所有者）
     * @param profile        远端安装根下的实例名（已归一化）
     * @param knownHostsFile known_hosts；主机 key 未知或不一致时直接拒绝，不回写
     * @param configSyncMode 本机受管配置的同步模式
     */
    record DeploySpec(SshTarget target, String profile, Path knownHostsFile, ConfigSyncMode configSyncMode) {
    }

    /**
     * 按需临时隧道参数。
     *
     * @param target         已解析的 SSH 目标
     * @param profile        远端安装根下的实例名（已归一化）
     * @param knownHostsFile known_hosts；主机 key 未知或不一致时直接拒绝
     */
    record TunnelSpec(SshTarget target, String profile, Path knownHostsFile) {
    }

    /**
     * 临时隧道建立结果：成功时带出本地隧道地址与远端身份，失败时带出阶段与失败码。
     */
    record TunnelResult(String target, String baseUrl, String instanceId, String fingerprint,
                        String appVersion, Integer protocolVersion, RemoteDeployResult.Failure failure) {
    }

    /**
     * 部署或复用远端后端。
     *
     * @return 部署结果：成功时带出隧道地址、远端身份、配置同步摘要与启动期接入码
     */
    RemoteDeployResult deploy(DeploySpec spec);

    /**
     * 按需打开通往远端既有后端的临时 SSH 本地转发（不传包、不改配置、不重启远端）。
     */
    TunnelResult openTunnel(TunnelSpec spec);

    /** 关闭当前持有的所有临时 SSH 隧道。 */
    void closeAllTunnels();
}
