package com.summit.lx.remote.infrastructure.persistence.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.summit.ddd.infrastructure.repository.AbstractRepository;
import com.summit.lx.remote.domain.model.RemoteDevice;
import com.summit.lx.remote.domain.model.RemoteDeviceKind;
import com.summit.lx.remote.domain.repo.RemoteDeviceRepository;
import com.summit.lx.remote.infrastructure.persistence.mapper.RemoteDeviceMapper;
import com.summit.lx.remote.infrastructure.persistence.po.RemoteDevicePO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@RequiredArgsConstructor
@Repository
public class RemoteDeviceRepositoryImpl extends AbstractRepository<RemoteDevice, RemoteDevicePO, String>
        implements RemoteDeviceRepository {

    private final RemoteDeviceMapper remoteDeviceMapper;

    @Override
    protected RemoteDevicePO toPO(RemoteDevice entity) {
        return RemoteDevicePO.builder()
                .deviceId(entity.deviceId())
                .name(entity.name())
                .kind(entity.kind().name())
                .publicKey(entity.publicKey())
                .fingerprint(entity.fingerprint())
                .createdAt(entity.createdAt())
                .build();
    }

    @Override
    protected RemoteDevice toModel(RemoteDevicePO po) {
        return new RemoteDevice(po.getDeviceId(), po.getName(),
                RemoteDeviceKind.valueOf(po.getKind()), po.getPublicKey(), po.getFingerprint(), po.getCreatedAt());
    }

    @Override
    protected BaseMapper<RemoteDevicePO> mapper() {
        return remoteDeviceMapper;
    }

    @Override
    public void update(RemoteDevice device) {
        updateById(device);
    }

    @Override
    public Optional<RemoteDevice> findById(String deviceId) {
        return super.findById(deviceId);
    }

    @Override
    public Optional<RemoteDevice> findByFingerprint(String fingerprint) {
        return findBy(new LambdaQueryWrapper<RemoteDevicePO>().eq(RemoteDevicePO::getFingerprint, fingerprint));
    }

    @Override
    public List<RemoteDevice> findAll() {
        return findListBy(null);
    }

    @Override
    public void deleteById(String deviceId) {
        delete(deviceId, RemoteDevicePO::getDeviceId);
    }
}
