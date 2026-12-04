package com.summit.dp.devicecontrol;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.dp.devicecontrol.DeviceProtocol.DeviceRpcRequest;
import com.summit.dp.devicecontrol.DeviceProtocol.DeviceRpcResponse;
import com.summit.dp.devicecontrol.DeviceProtocol.OnlineDeviceInfo;

import lombok.extern.slf4j.Slf4j;

import org.springframework.stereotype.Component;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;

/**
 * 在线移动设备连接注册表与 RPC 转发中心。
 *
 * <p>同一台手机只保留一条最新连接；新连接接入时静默关闭旧连接，旧连接异步触发关闭回调时
 * 按底层 {@link WebSocketSession} 实例引用比对，防止误删新连接。</p>
 */
@Slf4j
@Component
public class DeviceConnectionRegistry {

    private static final int MAX_MESSAGE_BYTES = 4 * 1024 * 1024;
    private static final int SEND_TIME_LIMIT_MS = 10_000;

    private final ObjectMapper objectMapper;
    private final Map<String, ConnectedDevice> devices = new ConcurrentHashMap<>();
    private final Map<String, PendingCall> pendingCalls = new ConcurrentHashMap<>();

    public DeviceConnectionRegistry(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /**
     * 登记刚建好的设备 WebSocket 会话。
     *
     * @param deviceId   设备标识
     * @param deviceName 设备名称
     * @param rawSession 原始 WS 会话
     */
    public void attach(String deviceId, String deviceName, WebSocketSession rawSession) {
        if (deviceId == null || deviceId.isBlank() || rawSession == null) {
            return;
        }
        // 单张 JPEG Base64 截图通常在 100KB~1MB，显式放大容器帧缓冲上限避免被 Tomcat 8KB 默认值踢断。
        rawSession.setTextMessageSizeLimit(MAX_MESSAGE_BYTES);
        WebSocketSession safeSession = new ConcurrentWebSocketSessionDecorator(
                rawSession, SEND_TIME_LIMIT_MS, MAX_MESSAGE_BYTES);

        ConnectedDevice entry = new ConnectedDevice(
                deviceId,
                deviceName == null ? "" : deviceName,
                rawSession,
                safeSession,
                Instant.now());

        ConnectedDevice previous = devices.put(deviceId, entry);
        if (previous != null && previous.rawSession != rawSession) {
            failDevicePendingCalls(deviceId, "设备重连，旧请求已中止");
            closeQuietly(previous.rawSession);
        }
        log.info("移动设备已接入控机通道: deviceId={}, name={}", deviceId, entry.deviceName);
    }

    /**
     * 按底层连接对象身份摘除已断开的设备连接。
     *
     * @param deviceId   设备标识
     * @param rawSession 断开回调里的原始会话对象
     */
    public void detach(String deviceId, WebSocketSession rawSession) {
        if (deviceId == null || rawSession == null) {
            return;
        }
        ConnectedDevice current = devices.get(deviceId);
        if (current != null && current.rawSession == rawSession && devices.remove(deviceId, current)) {
            failDevicePendingCalls(deviceId, "设备已断开连接");
            log.info("移动设备控机连接已断开: deviceId={}", deviceId);
        }
    }

    /**
     * 处理来自手机端的上行文本帧（{@code HELLO} / {@code PONG} / {@code RESPONSE}）。
     *
     * @param deviceId 发送方设备标识
     * @param payload  JSON 载荷
     */
    public void handleMessage(String deviceId, String payload) {
        if (deviceId == null || payload == null || payload.isBlank()) {
            return;
        }
        try {
            JsonNode root = objectMapper.readTree(payload);
            String type = root.path("type").asText("");
            switch (type) {
                case "HELLO" -> updateCapabilities(deviceId, root);
                case "RESPONSE" -> completePendingCall(root);
                case "PONG" -> log.trace("收到设备心跳回执: deviceId={}", deviceId);
                default -> log.debug("忽略未知设备消息类型: deviceId={}, type={}", deviceId, type);
            }
        } catch (Exception e) {
            log.warn("解析设备控机上行消息失败: deviceId={}, error={}", deviceId, e.getMessage());
        }
    }

    /**
     * 返回当前在线设备快照。
     */
    public List<OnlineDeviceInfo> listDevices() {
        return devices.values().stream()
                .map(ConnectedDevice::snapshot)
                .sorted(Comparator.comparing(OnlineDeviceInfo::deviceId))
                .collect(Collectors.toList());
    }

    /**
     * 向指定（或唯一在线）设备发送动作指令并等待同步响应。
     *
     * @param deviceId 目标设备标识；为空时仅在恰好一台设备在线时自动选中
     * @param action   原子动作名
     * @param params   动作参数
     * @param timeout  等待超时
     * @return 设备返回的业务响应
     */
    public DeviceRpcResponse invoke(String deviceId,
                                    String action,
                                    Map<String, Object> params,
                                    Duration timeout) {
        ConnectedDevice target = resolveTargetDevice(deviceId);
        String reqId = UUID.randomUUID().toString();
        CompletableFuture<DeviceRpcResponse> future = new CompletableFuture<>();
        pendingCalls.put(reqId, new PendingCall(target.deviceId, future));

        try {
            DeviceRpcRequest frame = new DeviceRpcRequest(
                    "REQUEST",
                    reqId,
                    action,
                    params == null ? Map.of() : params);
            String json = objectMapper.writeValueAsString(frame);
            target.safeSession.sendMessage(new TextMessage(json));
            return future.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            throw new IllegalStateException("设备响应超时（动作: " + action + "）", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("等待设备响应被中断", e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            String msg = cause != null ? cause.getMessage() : e.getMessage();
            throw new IllegalStateException(msg == null || msg.isBlank() ? "设备执行失败" : msg, cause);
        } catch (Exception e) {
            throw new IllegalStateException("发送控机指令失败: " + e.getMessage(), e);
        } finally {
            pendingCalls.remove(reqId);
        }
    }

    private ConnectedDevice resolveTargetDevice(String requestedDeviceId) {
        if (requestedDeviceId != null && !requestedDeviceId.isBlank()) {
            ConnectedDevice found = devices.get(requestedDeviceId.trim());
            if (found == null) {
                throw new IllegalStateException("设备不在线: " + requestedDeviceId.trim());
            }
            return found;
        }
        if (devices.isEmpty()) {
            throw new IllegalStateException("当前没有在线的手机设备，请确认手机端 LingXi 已开启「远程操控」并处于联网状态");
        }
        if (devices.size() > 1) {
            String ids = devices.values().stream()
                    .map(d -> d.deviceId + "(" + d.deviceName + ")")
                    .collect(Collectors.joining(", "));
            throw new IllegalStateException("当前有多个设备在线，请通过 deviceId 指定目标: " + ids);
        }
        return devices.values().iterator().next();
    }

    private void updateCapabilities(String deviceId, JsonNode root) {
        ConnectedDevice entry = devices.get(deviceId);
        if (entry == null) {
            return;
        }
        entry.updateCapabilities(
                root.path("accessibilityEnabled").asBoolean(false),
                root.path("screenWidth").asInt(0),
                root.path("screenHeight").asInt(0),
                root.path("model").asText(""),
                root.path("androidVersion").asText(""));
        log.debug("更新设备能力状态: deviceId={}, a11y={}, screen={}x{}",
                deviceId, entry.accessibilityEnabled, entry.screenWidth, entry.screenHeight);
    }

    private void completePendingCall(JsonNode root) {
        String reqId = root.path("reqId").asText("");
        if (reqId.isBlank()) {
            return;
        }
        PendingCall pending = pendingCalls.remove(reqId);
        if (pending == null) {
            return;
        }
        boolean ok = root.path("ok").asBoolean(false);
        JsonNode data = root.get("data");
        String error = root.path("error").asText("");
        pending.future.complete(new DeviceRpcResponse(ok, data, error));
    }

    private void failDevicePendingCalls(String deviceId, String reason) {
        pendingCalls.forEach((reqId, call) -> {
            if (deviceId.equals(call.deviceId) && pendingCalls.remove(reqId, call)) {
                call.future.completeExceptionally(new IllegalStateException(reason));
            }
        });
    }

    private void closeQuietly(WebSocketSession session) {
        try {
            if (session.isOpen()) {
                session.close();
            }
        } catch (Exception e) {
            log.debug("关闭旧设备 WS 连接失败: {}", e.getMessage());
        }
    }

    private record PendingCall(String deviceId, CompletableFuture<DeviceRpcResponse> future) {
    }

    private static final class ConnectedDevice {
        final String deviceId;
        final String deviceName;
        final WebSocketSession rawSession;
        final WebSocketSession safeSession;
        final Instant connectedAt;
        volatile boolean accessibilityEnabled;
        volatile int screenWidth;
        volatile int screenHeight;
        volatile String model = "";
        volatile String androidVersion = "";

        ConnectedDevice(String deviceId,
                        String deviceName,
                        WebSocketSession rawSession,
                        WebSocketSession safeSession,
                        Instant connectedAt) {
            this.deviceId = deviceId;
            this.deviceName = deviceName;
            this.rawSession = rawSession;
            this.safeSession = safeSession;
            this.connectedAt = connectedAt;
        }

        void updateCapabilities(boolean accessibilityEnabled,
                                int screenWidth,
                                int screenHeight,
                                String model,
                                String androidVersion) {
            this.accessibilityEnabled = accessibilityEnabled;
            this.screenWidth = screenWidth;
            this.screenHeight = screenHeight;
            this.model = model == null ? "" : model;
            this.androidVersion = androidVersion == null ? "" : androidVersion;
        }

        OnlineDeviceInfo snapshot() {
            return new OnlineDeviceInfo(
                    deviceId,
                    deviceName,
                    connectedAt,
                    accessibilityEnabled,
                    screenWidth,
                    screenHeight,
                    model,
                    androidVersion);
        }
    }
}
