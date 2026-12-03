package com.summit.dp.remote.domain.model;

import java.time.Instant;

/**
 * 远程接入设备。
 *
 * @param deviceId  设备标识，同时是 JWT 的 subject
 * @param name      展示名
 * @param kind      设备类型
 * @param createdAt 登记时刻
 */
public record RemoteDevice(String deviceId, String name, RemoteDeviceKind kind, Instant createdAt) {
}
