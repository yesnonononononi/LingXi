package com.summit.lx.remote.application;

import com.summit.lx.remote.domain.model.RemoteDevice;
import com.summit.lx.remote.domain.model.RemoteDeviceKind;
import com.summit.lx.remote.domain.repo.RemoteDeviceRepository;
import com.summit.lx.shared.exception.ClientException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * 设备台账。
 *
 * <p>这张表只回答一个问题：<b>这个设备标识还有没有访问资格</b>。撤销就是删行，
 * 该设备手上已经签出的 token 立刻失效，不需要换签署密钥，也不需要黑名单。</p>
 *
 * <p>设备标识由这里生成，不接受客户端自报：客户端自选标识就能撞掉别人的行，
 * 也能在撤销后顶着同一个标识回来。</p>
 */
@Slf4j
@Service
public class RemoteDeviceService {

    private static final int MAX_DEVICE_NAME_LENGTH = 32;

    private final SecureRandom random = new SecureRandom();
    private final RemoteDeviceRepository repository;
    private final ApplicationEventPublisher events;

    public RemoteDeviceService(RemoteDeviceRepository repository, ApplicationEventPublisher events) {
        this.repository = repository;
        this.events = events;
    }

    /**
     * 登记一台设备。
     *
     * <p><b>同一把公钥重新接入按幂等处理</b>：后端签署密钥或实例标识丢失后，官方恢复路径是
     * 客户端删掉本机记录再用新接入码接入，而客户端私钥是跨后端共用的，公钥指纹与台账里那行完全相同。
     * 此时如果按「新设备」插入，就会撞上 {@code uk_remote_device_fingerprint}，
     * 客户端既拿不到 deviceId（无法直连）、也拿不到新 token（无法自救），只能改库。
     * 因此这里沿用原 deviceId 刷新展示名与类型：变更的只是展示信息，身份没有变。</p>
     *
     * @throws ClientException 登记撞上随机 deviceId 冲突
     */
    public RemoteDevice register(String name, RemoteDeviceKind kind, String publicKey, String fingerprint) {
        RemoteDevice existing = repository.findByFingerprint(fingerprint).orElse(null);
        if (existing != null) {
            RemoteDevice refreshed = new RemoteDevice(existing.deviceId(), name, kind, publicKey, fingerprint,
                    existing.createdAt());
            repository.update(refreshed);
            log.info("远程接入：同一把设备密钥重新登记，沿用原设备标识 deviceId={} name={}",
                    refreshed.deviceId(), name);
            return refreshed;
        }
        RemoteDevice device = new RemoteDevice(nextDeviceId(kind), name, kind, publicKey, fingerprint, Instant.now());
        try {
            repository.save(device);
        } catch (DuplicateKeyException e) {
            throw new ClientException("设备登记冲突，请重试");
        }
        log.info("远程接入：设备已登记 deviceId={} name={} kind={} fingerprint={}",
                device.deviceId(), name, kind, fingerprint);
        return device;
    }

    public Optional<RemoteDevice> find(String deviceId) {
        return deviceId == null || deviceId.isBlank() ? Optional.empty() : repository.findById(deviceId);
    }

    /** 台账里的全部设备：先按类型（桌面端在前），同类型按登记时刻。 */
    public List<RemoteDevice> devices() {
        List<RemoteDevice> result = new ArrayList<>(repository.findAll());
        result.sort(Comparator.comparing((RemoteDevice device) -> device.kind() != RemoteDeviceKind.DESKTOP)
                .thenComparing(RemoteDevice::createdAt));
        return result;
    }

    /**
     * 台账里是否已有<b>可握手</b>的桌面端；决定启动期要不要重新下发接入码。
     *
     * <p>必须带上 {@link RemoteDevice#hasIdentity()}：旧凭证体系遗留行没有公钥，
     * 它永远换不到 token，把它算作「已有桌面端」会让设备被撤销后不再重开接入窗口。
     */
    public boolean hasDesktop() {
        return repository.findAll().stream()
                .anyMatch(device -> device.kind() == RemoteDeviceKind.DESKTOP && device.hasIdentity());
    }

    /**
     * 撤销设备：删掉台账行，该设备已签发的 token 立刻作废，
     * 并通知推送通道掐断它已经建立的长连接。
     *
     * @param callerDeviceId 当前请求所属设备，用于拒绝「撤销自己」
     * @throws ClientException 撤销的是当前设备，或设备不存在
     */
    public void revoke(String deviceId, String callerDeviceId) {
        if (deviceId != null && deviceId.equals(callerDeviceId)) {
            throw new ClientException("不能撤销当前正在使用的设备：撤销后本客户端会立即失去访问资格");
        }
        if (repository.findById(deviceId).isEmpty()) {
            throw new ClientException("设备不存在或已被撤销");
        }
        repository.deleteById(deviceId);
        events.publishEvent(new RemoteDeviceRevoked(deviceId));
        log.info("远程接入：设备已撤销 deviceId={}", deviceId);
    }

    /**
     * 归一化设备展示名：去掉控制字符与首尾空白，按 Unicode 码点判长。
     *
     * <p>按码点而不是 UTF-16 单元计数：宿主按字符数截断设备名，两边口径不一致时
     * 含 emoji 的名字会被这里误判超长。</p>
     *
     * @throws ClientException 清洗后为空，或超过 {@value #MAX_DEVICE_NAME_LENGTH} 个字符
     */
    static String normalizeName(String raw) {
        String cleaned = raw == null ? "" : raw.replaceAll("\\p{Cntrl}", "").strip();
        if (cleaned.isEmpty()) {
            throw new ClientException("设备名不能为空");
        }
        if (cleaned.codePointCount(0, cleaned.length()) > MAX_DEVICE_NAME_LENGTH) {
            throw new ClientException("设备名不能超过 " + MAX_DEVICE_NAME_LENGTH + " 个字符");
        }
        return cleaned;
    }

    private String nextDeviceId(RemoteDeviceKind kind) {
        String prefix = kind == RemoteDeviceKind.DESKTOP ? "desktop-" : "mobile-";
        return prefix + Long.toHexString(random.nextLong() & Long.MAX_VALUE);
    }
}
