package com.summit.dp.remote.application;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.nio.file.Path;
import java.time.Duration;

/**
 * 远程接入配置。
 *
 * <p>缺省值即生产口径：鉴权默认开启，密钥文件落在 {@code ~/.lingxi/remote}，与沙箱状态目录同级但互不影响。</p>
 *
 * @param enabled               是否启用统一鉴权。关闭等于回到「任何本机进程与网页都能驱动 agent」的裸奔状态，
 *                              仅供排查用，不作为可长期使用的运行档位
 * @param stateDirectory        密钥文件所在目录
 * @param tokenTtlDays          签发 token 的有效期（天）
 * @param pairingCodeTtlSeconds 配对码有效期（秒）
 * @param pairingMaxFailures    同一来源地址允许的连续配对失败次数，达到即锁定
 * @param pairingLockDuration   锁定时长
 */
@ConfigurationProperties("lingxi.remote")
public record RemoteAccessProperties(
        Boolean enabled,
        Path stateDirectory,
        Integer tokenTtlDays,
        Integer pairingCodeTtlSeconds,
        Integer pairingMaxFailures,
        Duration pairingLockDuration
) {
    public RemoteAccessProperties {
        enabled = enabled == null || enabled;
        stateDirectory = (stateDirectory == null
                ? Path.of(System.getProperty("user.home"), ".lingxi", "remote")
                : stateDirectory).toAbsolutePath().normalize();
        tokenTtlDays = tokenTtlDays == null || tokenTtlDays <= 0 ? 365 : tokenTtlDays;
        pairingCodeTtlSeconds = pairingCodeTtlSeconds == null || pairingCodeTtlSeconds <= 0
                ? 300 : pairingCodeTtlSeconds;
        pairingMaxFailures = pairingMaxFailures == null || pairingMaxFailures <= 0 ? 5 : pairingMaxFailures;
        pairingLockDuration = pairingLockDuration == null || pairingLockDuration.isNegative()
                || pairingLockDuration.isZero() ? Duration.ofMinutes(5) : pairingLockDuration;
    }
}
