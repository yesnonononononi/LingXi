package com.summit.lx.remote.domain.repo;

import com.summit.lx.remote.domain.model.RemoteDevice;

import java.util.List;
import java.util.Optional;

/**
 * 远程接入设备台账仓储。
 *
 * <p>这张台账是 token 有效性的唯一判据面：撤销设备 = 删行，已签发的 token 立刻失效。</p>
 */
public interface RemoteDeviceRepository {

    void save(RemoteDevice device);

    /** 按设备标识刷新台账行；行不存在时不做任何事。 */
    void update(RemoteDevice device);

    Optional<RemoteDevice> findById(String deviceId);

    /** 按公钥指纹查行：同一把密钥重新接入时要复用原行，而不是撞唯一索引失败。 */
    Optional<RemoteDevice> findByFingerprint(String fingerprint);

    List<RemoteDevice> findAll();

    void deleteById(String deviceId);
}
