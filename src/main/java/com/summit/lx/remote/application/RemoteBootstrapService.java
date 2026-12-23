package com.summit.lx.remote.application;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.summit.lx.remote.domain.model.RemoteDevice;
import com.summit.lx.remote.domain.model.RemoteDeviceKind;
import com.summit.lx.shared.config.PlainLongSerializer;
import com.summit.lx.shared.exception.ClientException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.security.PublicKey;
import java.util.Base64;

/**
 * 匿名入口的两步：接入与握手。
 *
 * <p><b>接入</b>：拿一次性接入码 + 设备自己生成的公钥，换一台「已登记设备」的身份。
 * 这一步完成后，服务器只留下一把公钥，拿不到任何可以冒充设备的秘密。</p>
 *
 * <p><b>握手</b>：设备标识 + 服务器现签的挑战串 + 设备私钥签名，换一张短期 token。
 * 后续请求只带 token，不必每次签名 —— 与 SSH 一次性完成 publickey 认证后复用会话是同一取舍。</p>
 *
 * <p>两步都不需要「已经有凭证」，因此旧设计里给本机回环开豁免的动机不再存在。</p>
 */
@Slf4j
@Service
public class RemoteBootstrapService {

    /** 接入码不可用只有一种对外口径：区分「不存在」与「已用过」等于告诉对方码是否曾经有效。 */
    private static final String CODE_REJECTED = "接入码无效或已被使用，请在服务端重新生成";

    /**
     * 握手失败只有一种对外口径。
     *
     * <p>「设备未登记」与「挑战已失效」如果返回不同文案，这个匿名端点就成了「哪些 deviceId 在册」
     * 的探测工具 —— 而挑战端点刻意对任意 deviceId 都照发挑战，正是为了不留这个缺口。</p>
     */
    private static final String HANDSHAKE_REJECTED = "握手失败：设备未登记或挑战已失效，请重新发起握手；仍然失败请重新接入";

    private final RemoteDeviceService devices;
    private final RemoteBootstrapCodes codes;
    private final RemoteChallengeService challenges;
    private final RemoteTokenService tokens;
    private final RemoteInstance instance;
    private final RemoteSigningKeyStore signingKeys;
    private final RemoteAttemptLimiter limiter;

    public RemoteBootstrapService(RemoteDeviceService devices, RemoteBootstrapCodes codes,
                                  RemoteChallengeService challenges, RemoteTokenService tokens,
                                  RemoteInstance instance, RemoteSigningKeyStore signingKeys,
                                  RemoteAttemptLimiter limiter) {
        this.devices = devices;
        this.codes = codes;
        this.challenges = challenges;
        this.tokens = tokens;
        this.instance = instance;
        this.signingKeys = signingKeys;
        this.limiter = limiter;
    }

    /**
     * 用一次性接入码登记本设备，并立刻给一张 token（省掉接入后马上又握一次手）。
     *
     * <p><b>顺序是「校验参数 → 扣额度并原子预占码 → 落库 → 提交消费 / 失败归还」</b>：
     * 预占把并发抢码挡在登记之前，避免同一码写进两条台账；落库异常则归还码，
     * 不让用户手里唯一的入场券白白作废。</p>
     *
     * @param clientAddress 来源地址，仅用于尝试限流
     * @param code          接入码
     * @param deviceName    设备展示名
     * @param kind          设备类型；解析不出按 MOBILE 处理（只影响展示与排序）
     * @param publicKeyDer  Ed25519 公钥（X.509 DER 的 Base64）
     * @throws ClientException 设备名不合法、公钥不可解析、码无效或已消费
     */
    public BootstrapResult bootstrap(String clientAddress, String code, String deviceName,
                                     String kind, String publicKeyDer) {
        limiter.ensureNotLocked(clientAddress);

        String name = RemoteDeviceService.normalizeName(deviceName);
        if (name == null) {
            throw new ClientException("设备名不能为空，且不超过 32 个字符");
        }
        PublicKey publicKey;
        try {
            publicKey = RemoteKeys.parseEd25519(publicKeyDer);
        } catch (RuntimeException e) {
            // 公钥不合法不消耗接入码：这是调用方自己的数据问题，不该让用户重新生成一次码。
            throw new ClientException("设备公钥无法解析，请重试");
        }
        String fingerprint = RemoteKeys.fingerprint(publicKey);
        String canonicalPublicKey = Base64.getEncoder().encodeToString(publicKey.getEncoded());

        limiter.beginAttempt(clientAddress);
        RemoteBootstrapCodes.Issued reserved = codes.reserve(code);
        if (reserved == null) {
            throw new ClientException(CODE_REJECTED);
        }
        RemoteDevice device;
        try {
            device = devices.register(name, parseKind(kind), canonicalPublicKey, fingerprint);
        } catch (RuntimeException e) {
            codes.release(reserved);
            throw e;
        }
        codes.commit(reserved);
        limiter.reset(clientAddress);

        return new BootstrapResult(instance.id(), signingKeys.fingerprint(),
                device.deviceId(), device.name(), device.kind().name(), device.fingerprint(),
                tokens.issue(device), tokens.ttlSeconds());
    }

    /**
     * 用设备私钥对挑战串签名，换一张 token。
     *
     * @throws ClientException 设备未登记、未登记公钥、挑战失效或签名不符（四者同一个对外文案）
     */
    public TokenResult handshake(String clientAddress, String deviceId, String challenge, String signature) {
        limiter.beginAttempt(clientAddress);

        RemoteDevice device = devices.find(deviceId).orElse(null);
        if (device == null || !device.hasIdentity()) {
            throw rejected(deviceId, "设备未登记或无公钥");
        }
        if (!challenges.consume(device.deviceId(), challenge)) {
            throw rejected(deviceId, "挑战未签发、已过期或已被消费");
        }
        boolean valid = RemoteKeys.verifyEd25519(RemoteKeys.parseEd25519(device.publicKey()),
                RemoteKeys.handshakePayload(instance.id(), signingKeys.fingerprint(), device.deviceId(), challenge),
                signature);
        if (!valid) {
            throw rejected(deviceId, "签名与握手原文不符");
        }
        limiter.reset(clientAddress);
        return new TokenResult(tokens.issue(device), tokens.ttlSeconds());
    }

    /** 新签一个挑战串；受来源锁定与单源配额约束，但设备标识不存在也照常返回，防枚举。 */
    public RemoteChallengeService.Issued challenge(String clientAddress, String deviceId) {
        limiter.ensureNotLocked(clientAddress);
        return challenges.issue(clientAddress, deviceId == null ? "" : deviceId.trim());
    }

    /** 真实原因只进日志，不进响应。 */
    private static ClientException rejected(String deviceId, String reason) {
        log.debug("远程接入：握手失败 deviceId={} 原因={}", deviceId, reason);
        return new ClientException(HANDSHAKE_REJECTED);
    }

    private static RemoteDeviceKind parseKind(String kind) {
        if (kind == null) {
            return RemoteDeviceKind.MOBILE;
        }
        try {
            return RemoteDeviceKind.valueOf(kind.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            return RemoteDeviceKind.MOBILE;
        }
    }

    /**
     * 接入结果。
     *
     * <p><b>{@code expiresInSeconds} 显式按数字下发</b>：全局把 {@code Long}/{@code long} 序列化成字符串
     * 是为防雪花 ID 丢精度，而有效期是时长不是 ID —— 客户端按整数解析它，拿到字符串整条响应就解析失败。</p>
     *
     * @param instanceId          后端实例标识，客户端按它归档凭证
     * @param fingerprint         后端签署密钥指纹，客户端记入 known_hosts 等价物
     * @param deviceId            设备标识
     * @param name                设备展示名
     * @param kind                设备类型
     * @param deviceFingerprint   设备公钥指纹
     * @param token               后续请求要带在 {@code Authorization: Bearer} 里的凭证
     * @param expiresInSeconds    凭证有效期（秒）
     */
    public record BootstrapResult(String instanceId, String fingerprint, String deviceId, String name,
                                  String kind, String deviceFingerprint, String token,
                                  @JsonSerialize(using = PlainLongSerializer.class) long expiresInSeconds) {
    }

    /**
     * 握手结果。
     *
     * @param token            新签发的凭证
     * @param expiresInSeconds 有效期（秒），同 {@link BootstrapResult} 按数字下发
     */
    public record TokenResult(String token,
                              @JsonSerialize(using = PlainLongSerializer.class) long expiresInSeconds) {
    }
}
