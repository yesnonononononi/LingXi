package com.summit.dp.remote.application;

import com.summit.dp.remote.domain.model.RemoteDeviceKind;

/**
 * 从 token 解出的设备身份。
 *
 * @param deviceId 设备标识（JWT subject），鉴权时必须回查台账确认仍然有效
 * @param name     设备展示名（仅用于日志与展示，不参与判定）
 * @param kind     设备类型字符串（仅用于展示，不参与判定）
 */
public record RemoteToken(String deviceId, String name, RemoteDeviceKind kind) {
}
