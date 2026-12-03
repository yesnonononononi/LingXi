package com.summit.dp.remote.application;

import com.summit.dp.remote.domain.model.RemoteDevice;
import com.summit.dp.remote.domain.model.RemoteDeviceKind;
import com.summit.dp.remote.domain.repo.RemoteDeviceRepository;
import com.summit.dp.shared.exception.ClientException;

import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import lombok.extern.slf4j.Slf4j;

/**
 * 远程接入的设备台账与配对流程。
 *
 * <p>配对是一次性凭证交换：桌面端生成 6 位码（5 分钟有效、单次消费），手机端提交码与设备名换 token。
 * 兑换接口是全链路唯一的匿名入口，因此必须自带失败限流 —— 否则 6 位数字可以在有效期内被穷举。</p>
 *
 * <p><b>状态归属</b>：配对码与失败窗口都在内存里，进程重启即清空（配对是一次性动作，不需要跨重启存活）；
 * 设备台账在库里，撤销后永久生效。</p>
 */
@Slf4j
@Service
public class RemoteDeviceService {

    /** 本机桌面端的固定设备标识；启动期 ensure，不允许撤销。 */
    public static final String LOCAL_DESKTOP_ID = "local-desktop";

    private static final int PAIRING_CODE_BOUND = 1_000_000;
    private static final int MAX_DEVICE_NAME_LENGTH = 32;

    private final SecureRandom random = new SecureRandom();

    private final RemoteDeviceRepository repository;
    private final RemoteTokenService tokenService;
    private final RemoteAccessProperties properties;

    /** 未兑现已发出的配对码：码 → 过期时刻。 */
    private final Map<String, Instant> pairingCodes = new ConcurrentHashMap<>();
    /** 匿名兑换接口的失败窗口：来源地址 → 失败计数与锁定截止。 */
    private final Map<String, Attempt> attempts = new ConcurrentHashMap<>();

    public RemoteDeviceService(RemoteDeviceRepository repository, RemoteTokenService tokenService,
                               RemoteAccessProperties properties) {
        this.repository = repository;
        this.tokenService = tokenService;
        this.properties = properties;
    }

    /**
     * 保证本机桌面端占一行。
     *
     * <p>为什么本机也要登记：鉴权不按来源地址豁免，桌面端只是「另一个已登记设备」。
     * 行是幂等补齐的 —— 若被外部手段删掉，下次启动自动重建，不会把桌面端锁在门外。</p>
     *
     * <p><b>不能在 {@code @PostConstruct} 里调</b>：建库是优先级最高的 ApplicationRunner，
     * 控制器的依赖初始化早于它，那时表还不存在（实测报 {@code Table "REMOTE_DEVICE" not found}）。</p>
     */
    public RemoteDevice ensureLocalDesktop() {
        return repository.findById(LOCAL_DESKTOP_ID)
                .orElseGet(() -> {
                    RemoteDevice desktop = new RemoteDevice(LOCAL_DESKTOP_ID, "本机桌面端",
                            RemoteDeviceKind.DESKTOP, Instant.now());
                    repository.save(desktop);
                    log.info("远程接入：已登记本机桌面端设备台账");
                    return desktop;
                });
    }

    /** 为本机桌面端签发访问凭证；调用方负责把它交付给渲染层。 */
    public String issueLocalDesktopToken() {
        return tokenService.issue(ensureLocalDesktop());
    }

    /** 生成一次性配对码。 */
    public PairingCode issuePairingCode() {
        purgeExpiredCodes();
        while (true) {
            String code = String.format("%06d", random.nextInt(PAIRING_CODE_BOUND));
            Instant expiresAt = Instant.now().plusSeconds(properties.pairingCodeTtlSeconds());
            if (pairingCodes.putIfAbsent(code, expiresAt) == null) {
                return new PairingCode(code, expiresAt);
            }
        }
    }

    /**
     * 用配对码兑换 token。
     *
     * @param clientAddress 来源地址，仅用于失败限流
     * @param code          6 位配对码
     * @param deviceName    设备展示名
     * @throws ClientException 码无效、已过期、被锁定或设备名不合法
     */
    public PairResult exchange(String clientAddress, String code, String deviceName) {
        purgeExpiredCodes();
        Instant now = Instant.now();
        Attempt current = attempts.get(clientAddress);
        if (current != null && current.lockedUntil() != null && current.lockedUntil().isAfter(now)) {
            throw new ClientException("配对失败次数过多，请 "
                    + Math.max(1, (current.lockedUntil().getEpochSecond() - now.getEpochSecond()) / 60 + 1)
                    + " 分钟后再试");
        }

        String name = normalizeDeviceName(deviceName);
        if (name == null) {
            throw new ClientException("设备名不能为空，且不超过 " + MAX_DEVICE_NAME_LENGTH + " 个字符");
        }

        // 单次消费：无论后面是否成功，码都作废，避免一次配对码被复用。
        Instant expiresAt = code == null ? null : pairingCodes.remove(code);
        if (expiresAt == null || expiresAt.isBefore(now)) {
            recordFailure(clientAddress, now);
            throw new ClientException("配对码无效或已过期，请在电脑端重新生成");
        }

        attempts.remove(clientAddress);
        RemoteDevice device = new RemoteDevice(nextDeviceId(), name, RemoteDeviceKind.MOBILE, now);
        repository.save(device);
        log.info("远程接入：设备已配对 deviceId={} name={} from={}", device.deviceId(), name, clientAddress);
        return new PairResult(device.deviceId(), device.name(), device.kind().name(), tokenService.issue(device));
    }

    /** 台账里的全部设备，桌面端在前。 */
    public List<RemoteDevice> devices() {
        List<RemoteDevice> result = new ArrayList<>(repository.findAll());
        result.sort((left, right) -> {
            boolean leftLocal = LOCAL_DESKTOP_ID.equals(left.deviceId());
            boolean rightLocal = LOCAL_DESKTOP_ID.equals(right.deviceId());
            if (leftLocal != rightLocal) {
                return leftLocal ? -1 : 1;
            }
            return left.createdAt().compareTo(right.createdAt());
        });
        return result;
    }

    /**
     * 撤销设备：删掉台账行，该设备已签发的 token 立刻作废。
     *
     * @throws ClientException 撤销本机桌面端时拒绝（否则桌面端下次请求即 401，且没有界面可以自救）
     */
    public void revoke(String deviceId) {
        if (LOCAL_DESKTOP_ID.equals(deviceId)) {
            throw new ClientException("本机桌面端不可撤销：撤销后桌面端会立即失去访问资格");
        }
        if (repository.findById(deviceId).isEmpty()) {
            throw new ClientException("设备不存在或已被撤销");
        }
        repository.deleteById(deviceId);
        log.info("远程接入：设备已撤销 deviceId={}", deviceId);
    }

    private void purgeExpiredCodes() {
        Instant now = Instant.now();
        pairingCodes.entrySet().removeIf(entry -> entry.getValue().isBefore(now));
    }

    private void recordFailure(String clientAddress, Instant now) {
        attempts.compute(clientAddress, (key, previous) -> {
            int failures = (previous == null ? 0 : previous.failures()) + 1;
            if (failures >= properties.pairingMaxFailures()) {
                return new Attempt(0, now.plus(properties.pairingLockDuration()));
            }
            return new Attempt(failures, previous == null ? null : previous.lockedUntil());
        });
    }

    private String nextDeviceId() {
        return "mobile-" + Long.toHexString(random.nextLong() & Long.MAX_VALUE);
    }

    /** 去掉首尾空白与控制字符；空或超长返回 null。 */
    private String normalizeDeviceName(String raw) {
        if (raw == null) {
            return null;
        }
        String cleaned = raw.replaceAll("\\p{Cntrl}", "").strip();
        if (cleaned.isEmpty() || cleaned.length() > MAX_DEVICE_NAME_LENGTH) {
            return null;
        }
        return cleaned;
    }

    /**
     * 一次配对码。
     *
     * @param code      6 位数字
     * @param expiresAt 过期时刻
     */
    public record PairingCode(String code, Instant expiresAt) {
    }

    /**
     * 配对成功的结果。
     *
     * @param deviceId 设备标识
     * @param name     设备展示名
     * @param kind     设备类型
     * @param token    后续请求要带在 {@code Authorization: Bearer} 里的凭证
     */
    public record PairResult(String deviceId, String name, String kind, String token) {
    }

    /** 来源地址的失败窗口；{@code lockedUntil} 为 null 表示尚未锁定。 */
    private record Attempt(int failures, Instant lockedUntil) {
    }
}
