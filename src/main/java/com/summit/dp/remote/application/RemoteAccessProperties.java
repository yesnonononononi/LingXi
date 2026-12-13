package com.summit.dp.remote.application;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.nio.file.Path;
import java.time.Duration;

/**
 * 远程接入配置。
 *
 * <p>缺省值即生产口径：鉴权默认开启，密钥与台账落在 {@code ~/.lingxi/remote}，与沙箱状态目录同级但互不影响。</p>
 *
 * @param enabled               是否启用接入层。false 时鉴权过滤器与接入码发布<b>整个不装配</b>，
 *                              等价于移除本模块（回到「任何本机进程与网页都能驱动 agent」的状态），
 *                              仅用于隔离排查，不是可长期使用的运行档位
 * @param stateDirectory        密钥、实例标识与接入码所在目录
 * @param tokenTtl              签发 token 的有效期；客户端持有私钥可随时重新握手，
 *                              因此这里取短有效期，把泄露窗口压到一天以内
 * @param pairingCodeTtlSeconds 界面申请的一次性接入码有效期（秒）
 * @param challengeTtlSeconds   握手挑战串有效期（秒）
 * @param pairingMaxFailures    同一来源地址允许的连续失败次数，达到即锁定
 * @param pairingLockDuration   锁定时长
 */
@ConfigurationProperties("lingxi.remote")
public record RemoteAccessProperties(
        Boolean enabled,
        Path stateDirectory,
        Duration tokenTtl,
        Integer pairingCodeTtlSeconds,
        Integer challengeTtlSeconds,
        Integer pairingMaxFailures,
        Duration pairingLockDuration
) {
    public RemoteAccessProperties {
        enabled = enabled == null || enabled;
        stateDirectory = (stateDirectory == null
                ? Path.of(System.getProperty("user.home"), ".lingxi", "remote")
                : stateDirectory).toAbsolutePath().normalize();
        tokenTtl = tokenTtl == null || tokenTtl.isNegative() || tokenTtl.isZero()
                ? Duration.ofDays(1) : tokenTtl;
        pairingCodeTtlSeconds = pairingCodeTtlSeconds == null || pairingCodeTtlSeconds <= 0
                ? 300 : pairingCodeTtlSeconds;
        challengeTtlSeconds = challengeTtlSeconds == null || challengeTtlSeconds <= 0
                ? 60 : challengeTtlSeconds;
        pairingMaxFailures = pairingMaxFailures == null || pairingMaxFailures <= 0 ? 5 : pairingMaxFailures;
        pairingLockDuration = pairingLockDuration == null || pairingLockDuration.isNegative()
                || pairingLockDuration.isZero() ? Duration.ofMinutes(5) : pairingLockDuration;
    }
}
