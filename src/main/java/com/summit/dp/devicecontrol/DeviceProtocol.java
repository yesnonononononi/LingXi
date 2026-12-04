package com.summit.dp.devicecontrol;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.Map;

/**
 * 手机远程控机协议定义（PC 后端 ↔ Android 客户端 WebSocket 帧与在线状态视图）。
 */
public final class DeviceProtocol {

    private DeviceProtocol() {
    }

    /**
     * 在线移动设备状态信息。
     *
     * @param deviceId             设备唯一标识
     * @param deviceName           设备名称
     * @param connectedAt          连接建立时间
     * @param accessibilityEnabled 无障碍服务是否就绪
     * @param screenWidth          屏幕宽度（px）
     * @param screenHeight         屏幕高度（px）
     * @param model                设备型号
     * @param androidVersion       Android 系统版本
     */
    public record OnlineDeviceInfo(
            String deviceId,
            String deviceName,
            Instant connectedAt,
            boolean accessibilityEnabled,
            int screenWidth,
            int screenHeight,
            String model,
            String androidVersion) {
    }

    /**
     * 下行设备 RPC 请求帧。
     *
     * @param type   固定为 {@code REQUEST}
     * @param reqId  请求关联 ID
     * @param action 动作名
     * @param params 动作参数
     */
    public record DeviceRpcRequest(
            String type,
            String reqId,
            String action,
            Map<String, Object> params) {
    }

    /**
     * 上行设备 RPC 响应解析结果。
     *
     * @param ok    执行是否成功
     * @param data  成功载荷
     * @param error 失败原因
     */
    public record DeviceRpcResponse(
            boolean ok,
            JsonNode data,
            String error) {
    }
}
