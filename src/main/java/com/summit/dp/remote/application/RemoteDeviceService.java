package com.summit.dp.remote.application;

import com.summit.dp.remote.domain.model.RemoteDevice;
import com.summit.dp.remote.domain.model.RemoteDeviceKind;
import com.summit.dp.remote.domain.repo.RemoteDeviceRepository;
import com.summit.dp.shared.exception.ClientException;
import lombok.extern.slf4j.Slf4j;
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

    public RemoteDeviceService(RemoteDeviceRepository repository) {
        this.repository = repository;
    }

    /**
     * 登记一台新设备。
     *
     * @throws ClientException 同一把公钥已经登记过
     */
    public RemoteDevice register(String name, RemoteDeviceKind kind, String publicKey, String fingerprint) {
        RemoteDevice device = new RemoteDevice(nextDeviceId(kind), name, kind, publicKey, fingerprint, Instant.now());
        try {
            repository.save(device);
        } catch (DuplicateKeyException e) {
            throw new ClientException("这把设备密钥已经登记过，请直接连接");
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

    /** 台账里是否已有桌面端；决定启动期要不要重新下发接入码。 */
    public boolean hasDesktop() {
        return repository.findAll().stream().anyMatch(device -> device.kind() == RemoteDeviceKind.DESKTOP);
    }

    /**
     * 撤销设备：删掉台账行，该设备已签发的 token 立刻作废。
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
        log.info("远程接入：设备已撤销 deviceId={}", deviceId);
    }

    /** 去掉首尾空白与控制字符；空或超长返回 null。 */
    static String normalizeName(String raw) {
        if (raw == null) {
            return null;
        }
        String cleaned = raw.replaceAll("\\p{Cntrl}", "").strip();
        if (cleaned.isEmpty() || cleaned.length() > MAX_DEVICE_NAME_LENGTH) {
            return null;
        }
        return cleaned;
    }

    private String nextDeviceId(RemoteDeviceKind kind) {
        String prefix = kind == RemoteDeviceKind.DESKTOP ? "desktop-" : "mobile-";
        return prefix + Long.toHexString(random.nextLong() & Long.MAX_VALUE);
    }
}
