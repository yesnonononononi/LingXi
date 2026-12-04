package com.summit.dp.devicecontrol;

import lombok.extern.slf4j.Slf4j;

import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

/**
 * 手机设备控机 WebSocket 通道处理器。
 */
@Slf4j
@Component
public class DeviceWebSocketHandler extends TextWebSocketHandler {

    private final DeviceConnectionRegistry registry;

    public DeviceWebSocketHandler(DeviceConnectionRegistry registry) {
        this.registry = registry;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        String deviceId = attributeString(session, DeviceWebSocketHandshakeInterceptor.DEVICE_ID_ATTR);
        if (deviceId.isBlank()) {
            closeQuietly(session);
            return;
        }
        String deviceName = attributeString(session, DeviceWebSocketHandshakeInterceptor.DEVICE_NAME_ATTR);
        registry.attach(deviceId, deviceName, session);
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        String deviceId = attributeString(session, DeviceWebSocketHandshakeInterceptor.DEVICE_ID_ATTR);
        if (!deviceId.isBlank()) {
            registry.handleMessage(deviceId, message.getPayload());
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        String deviceId = attributeString(session, DeviceWebSocketHandshakeInterceptor.DEVICE_ID_ATTR);
        if (!deviceId.isBlank()) {
            registry.detach(deviceId, session);
        }
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        log.debug("设备控机 WS 传输异常: session={}, error={}", session.getId(), exception.getMessage());
        String deviceId = attributeString(session, DeviceWebSocketHandshakeInterceptor.DEVICE_ID_ATTR);
        if (!deviceId.isBlank()) {
            registry.detach(deviceId, session);
        }
        closeQuietly(session);
    }

    private String attributeString(WebSocketSession session, String key) {
        Object value = session.getAttributes().get(key);
        return value == null ? "" : value.toString();
    }

    private void closeQuietly(WebSocketSession session) {
        try {
            if (session.isOpen()) {
                session.close();
            }
        } catch (Exception e) {
            log.debug("关闭设备控机 WS 会话失败: {}", e.getMessage());
        }
    }
}
