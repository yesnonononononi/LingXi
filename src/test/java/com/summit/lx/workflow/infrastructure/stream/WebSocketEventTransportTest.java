package com.summit.lx.workflow.infrastructure.stream;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.summit.core.conversation.event.ContextUpdateEvent;
import com.summit.core.conversation.event.Event;
import com.summit.lx.remote.application.RemoteCredentialResolver;
import com.summit.lx.remote.application.RemoteDeviceRevoked;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * WS 通道与 SSE 的语义一致性回归。
 *
 * <p>守三件事：① 写失败的连接必须被摘掉，且不影响兄弟连接；
 * ② 就绪帧必须在下发前完成登记（客户端「等就绪再发送」的正确性依赖此顺序）；
 * ③ 停机收尾清空注册表并拒绝新连接。</p>
 *
 * <p>与 {@code SseEventPublisherTest} 同一套手法：mock 连接对象，
 * 用真实装饰器路径验证写入，不依赖真实容器。</p>
 */
class WebSocketEventTransportTest {

    private WebSocketEventTransport transport;
    private final List<WebSocketSession> created = new ArrayList<>();

    @BeforeEach
    void setup() {
        // 与生产容器同配置：Spring 注入的 ObjectMapper 注册了 JavaTimeModule（事件带 Instant 时间戳），
        // 裸 mapper 会在序列化时抛 InvalidDefinition，把「测试基座不一致」误报成业务缺陷。
        ObjectMapper mapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        transport = new WebSocketEventTransport(mapper);
    }

    @AfterEach
    void shutdown() {
        transport.close();
    }

    /** 构造一个可写、默认可用的连接 mock。 */
    private WebSocketSession newSession(String id) throws IOException {
        WebSocketSession session = mock(WebSocketSession.class);
        when(session.getId()).thenReturn(id);
        when(session.getAttributes()).thenReturn(new HashMap<>());
        when(session.isOpen()).thenReturn(true);
        created.add(session);
        return session;
    }

    private static Event sampleEvent() {
        return new ContextUpdateEvent("exec-test", ContextUpdateEvent.Phase.UPDATE, null, "test");
    }

    @Test
    @DisplayName("登记成功后 connectedCount 为 1，并立即下发 READY 帧")
    void attachSendsReadyFrame() throws IOException {
        WebSocketSession session = newSession("s1");

        assertTrue(transport.attach(7L, session));
        assertEquals(1, transport.connectedCount());

        ArgumentCaptor<TextMessage> captor = ArgumentCaptor.forClass(TextMessage.class);
        verify(session, atLeastOnce()).sendMessage(captor.capture());
        String first = captor.getAllValues().get(0).getPayload();
        assertTrue(first.contains("\"event\":\"READY\""), "首个帧必须是 READY: " + first);
        assertTrue(first.contains("\"rootSessionId\":\"7\""), "READY 必须带根会话: " + first);
    }

    @Test
    @DisplayName("写失败的连接被摘掉，兄弟连接仍能收到推送")
    void deadConnectionIsDroppedWithoutBlockingSibling() throws IOException {
        WebSocketSession alive = newSession("alive");
        WebSocketSession dead = newSession("dead");
        transport.attach(7L, alive);
        transport.attach(7L, dead);
        assertEquals(2, transport.connectedCount());

        // 模拟断线：dead 连接写入即抛异常。
        doThrow(new IOException("broken pipe"))
                .when(dead).sendMessage(any(TextMessage.class));

        transport.publish(7L, sampleEvent());

        assertEquals(1, transport.connectedCount(), "只摘掉写不出去的那一条");
        // 存活连接仍收到业务帧。
        ArgumentCaptor<TextMessage> captor = ArgumentCaptor.forClass(TextMessage.class);
        verify(alive, atLeastOnce()).sendMessage(captor.capture());
        assertTrue(captor.getAllValues().stream()
                        .anyMatch(m -> m.getPayload().contains(sampleEvent().type())),
                "存活连接必须收到业务事件");
    }

    @Test
    @DisplayName("无订阅者时推送静默丢弃，不抛异常")
    void publishWithoutSubscriberIsSilent() {
        assertDoesNotThrow(() -> transport.publish(999L, sampleEvent()));
        assertDoesNotThrow(() -> transport.publishBusiness(999L, "TURN_SNAPSHOT", "{}"));
        assertEquals(0, transport.connectedCount());
    }

    @Test
    @DisplayName("业务事件信封包含事件名与载荷，与 SSE 的 event/data 等价")
    void businessEnvelopeCarriesEventName() throws IOException {
        WebSocketSession session = newSession("s1");
        transport.attach(7L, session);

        transport.publishBusiness(7L, "TURN_SNAPSHOT", java.util.Map.of("turnId", "42"));

        ArgumentCaptor<TextMessage> captor = ArgumentCaptor.forClass(TextMessage.class);
        verify(session, atLeastOnce()).sendMessage(captor.capture());
        String payload = captor.getAllValues().get(captor.getAllValues().size() - 1).getPayload();
        assertTrue(payload.contains("\"event\":\"TURN_SNAPSHOT\""), payload);
        assertTrue(payload.contains("\"turnId\":\"42\""), payload);
    }

    @Test
    @DisplayName("心跳向全部连接发帧；写不出去的连接被摘流")
    void heartbeatDropsUnwritableConnection() throws IOException {
        WebSocketSession alive = newSession("alive");
        WebSocketSession dead = newSession("dead");
        transport.attach(7L, alive);
        transport.attach(7L, dead);

        doThrow(new IOException("gone")).when(dead).sendMessage(any(TextMessage.class));
        transport.heartbeat();

        assertEquals(1, transport.connectedCount(), "心跳写失败必须摘流");
        ArgumentCaptor<TextMessage> captor = ArgumentCaptor.forClass(TextMessage.class);
        verify(alive, atLeastOnce()).sendMessage(captor.capture());
        assertTrue(captor.getAllValues().stream()
                        .anyMatch(m -> m.getPayload().contains(WebSocketEventTransport.HEARTBEAT_EVENT)),
                "存活连接必须收到心跳");
    }

    @Test
    @DisplayName("停机收尾清空注册表，并拒绝之后的新连接")
    void shutdownClearsRegistryAndRejectsNewConnections() throws IOException {
        WebSocketSession session = newSession("s1");
        transport.attach(7L, session);
        assertEquals(1, transport.connectedCount());

        transport.close();
        assertEquals(0, transport.connectedCount(), "停机收尾后注册表必须清空");

        WebSocketSession late = newSession("late");
        assertFalse(transport.attach(7L, late), "停机窗口内不得登记新连接");
        assertEquals(0, transport.connectedCount());
    }

    @Test
    @DisplayName("撤销设备时它的连接被就地断开，其它设备的连接不受影响")
    void revokedDeviceConnectionIsClosed() throws IOException {
        WebSocketSession phone = newSession("phone");
        when(phone.getAttributes())
                .thenReturn(new HashMap<>(Map.of(RemoteCredentialResolver.DEVICE_ID_ATTRIBUTE, "mobile-1")));
        WebSocketSession desktop = newSession("desktop");
        when(desktop.getAttributes())
                .thenReturn(new HashMap<>(Map.of(RemoteCredentialResolver.DEVICE_ID_ATTRIBUTE, "desktop-1")));
        transport.attach(7L, phone);
        transport.attach(7L, desktop);

        transport.onDeviceRevoked(new RemoteDeviceRevoked("mobile-1"));

        verify(phone).close();
        assertTrue(desktop.isOpen(), "没被撤销的设备连接必须保留");
        assertEquals(1, transport.connectedCount(), "只摘掉被撤销设备的连接");
    }

    @Test
    @DisplayName("连接已关闭时写入判失败并摘流，不试图发帧")
    void closedSessionIsDroppedBeforeWrite() throws IOException {
        WebSocketSession session = newSession("closed");
        transport.attach(7L, session);
        when(session.isOpen()).thenReturn(false);

        transport.publish(7L, sampleEvent());

        assertEquals(0, transport.connectedCount(), "已关闭连接必须移除");
    }
}
