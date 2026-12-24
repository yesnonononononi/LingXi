package com.summit.lx.ssh.application;

import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.ssh.application.port.SshRemoteDeployer;
import com.summit.lx.ssh.domain.model.ConfigSyncMode;
import com.summit.lx.ssh.domain.model.RemoteDeployResult;
import com.summit.lx.ssh.domain.model.SshTarget;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * SSH 远端后端的部署入口：收敛目标、profile 与配置同步模式，再交给 SSH 执行器。
 *
 * <p>「接入与切换」不在这里：执行器只把远端后端跑到就绪并带出身份与启动期接入码，
 * 客户端用自己的设备私钥完成接入（私钥只在宿主进程里）。</p>
 */
@Service
@RequiredArgsConstructor
public class SshRemoteDeployService {

    private final SshHostService hostService;
    private final SshRemoteDeployer deployer;

    /**
     * 部署请求。
     *
     * @param target         已解析或待解析的目标：config 别名或 {@code [user@]host[:port]}
     * @param configPath     指定 ssh config 路径；为空读 {@code ~/.ssh/config}
     * @param profile        远端安装根下的实例名；为空就是 {@code default}
     * @param configSyncMode 本机受管配置同步模式；为空默认 {@link ConfigSyncMode#SEED_IF_EMPTY}
     */
    public record DeployRequest(String target, String configPath, String profile, ConfigSyncMode configSyncMode) {
    }

    public RemoteDeployResult deploy(DeployRequest request) {
        SshTarget target = hostService.resolve(request == null ? null : request.target(),
                request == null ? null : request.configPath());
        String profile;
        try {
            profile = SshRemoteCommands.normalizeProfile(request.profile());
        } catch (IllegalArgumentException e) {
            throw new ClientException(e.getMessage(), e);
        }
        ConfigSyncMode mode = request.configSyncMode() == null ? ConfigSyncMode.SEED_IF_EMPTY : request.configSyncMode();
        return deployer.deploy(new SshRemoteDeployer.DeploySpec(
                target, profile, SshPaths.defaultKnownHostsFile(), mode));
    }
}
