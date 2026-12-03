package com.summit.dp.remote.domain.repo;

import com.summit.dp.remote.domain.model.RemoteDevice;

import java.util.List;
import java.util.Optional;

/**
 * 远程接入设备台账仓储。
 *
 * <p>这张台账是 token 有效性的唯一判据面：撤销设备 = 删行，已签发的 token 立刻失效。</p>
 */
public interface RemoteDeviceRepository {

    void save(RemoteDevice device);

    Optional<RemoteDevice> findById(String deviceId);

    List<RemoteDevice> findAll();

    void deleteById(String deviceId);
}
