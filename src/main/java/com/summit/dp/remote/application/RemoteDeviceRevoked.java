package com.summit.dp.remote.application;

/**
 * 设备被撤销。
 *
 * <p>撤销只删台账行，鉴权在下一个请求就会拒绝，但已经建立的长连接（WebSocket / SSE）
 * 不会因此断开 —— 它们握手时校验过一次，之后只按会话分桶推送。因此撤销必须额外发一条通知，
 * 由推送通道把该设备的连接就地掐断，否则被撤销的设备可以继续无限期接收全部推送。</p>
 *
 * @param deviceId 被撤销的设备标识
 */
public record RemoteDeviceRevoked(String deviceId) {
}
