package com.summit.lx.ssh.domain.model;

/**
 * 一次远端后端部署的结果。
 *
 * <p>成功时带出客户端「切换并接入」所需的全部事实：{@code baseUrl} 是本地隧道地址，
 * {@code instanceId} / {@code fingerprint} 用来判断本机是否已经登记过这台后端，
 * {@code bootstrapCode} 是远端启动期一次性接入码（没有则为 {@code null}，说明早已接入过或窗口已关闭）。</p>
 *
 * @param target          部署目标描述（{@code [user@]host[:port]}）
 * @param remoteRoot      远端安装根目录（如 {@code $HOME/.lingxi-remote/default}）
 * @param baseUrl         经隧道访问远端后端的本地地址；失败时为 {@code null}
 * @param instanceId      远端后端实例标识
 * @param fingerprint     远端后端签署密钥指纹
 * @param appVersion      远端后端自报的应用版本
 * @param protocolVersion 远端后端的接入协议版本
 * @param bootstrapCode   启动期一次性接入码；远端已经接入过时为空
 * @param configSync      本机配置同步结果；提前失败时为 {@code null}
 * @param failure         失败归因；成功时为 {@code null}
 */
public record RemoteDeployResult(String target, String remoteRoot, String baseUrl, String instanceId,
                                 String fingerprint, String appVersion, Integer protocolVersion,
                                 String bootstrapCode, ConfigSyncReport configSync, Failure failure) {

    /** 是否已把远端后端跑到就绪并拿到身份。 */
    public boolean succeeded() {
        return failure == null;
    }

    /**
     * 失败归因。
     *
     * @param stage   卡在哪个阶段
     * @param code    机器可读失败码
     * @param message 给人看的原因与处置提示
     */
    public record Failure(RemoteDeployStage stage, RemoteDeployFailureCode code, String message) {
    }
}
