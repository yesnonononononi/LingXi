package com.summit.lx.terminal.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.lx.remote.application.RemoteCredentialResolver;
import com.summit.lx.shared.ws.DeviceWebSocketRegistry;
import com.summit.lx.terminal.application.TerminalProperties;
import com.summit.lx.terminal.application.TerminalSessionService;
import com.summit.lx.terminal.domain.model.ShellDescriptor;
import com.summit.lx.terminal.domain.model.TerminalExitInfo;
import com.summit.lx.terminal.domain.model.TerminalSessionSpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class TerminalWebSocketHandlerTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private TerminalSessionService sessionService;
    private DeviceWebSocketRegistry deviceRegistry;
    private TerminalWebSocketHandler handler;

    @BeforeEach
    void setUp() {
        sessionService = mock(TerminalSessionService.class);
        when(sessionService.properties()).thenReturn(new TerminalProperties(
                16, 8, Duration.ofSeconds(10), 131_072, Duration.ofSeconds(60), null));
        deviceRegistry = new DeviceWebSocketRegistry();
        handler = new TerminalWebSocketHandler(sessionService, deviceRegistry, objectMapper);
    }

    @AfterEach
    void tearDown() {
        handler.destroy();
    }

    private static WebSocketSession mockSession(String id, String deviceId) {
        WebSocketSession session = mock(WebSocketSession.class);
        when(session.getId()).thenReturn(id);
        when(session.isOpen()).thenReturn(true);
        Map<String, Object> attrs = new HashMap<>();
        if (deviceId != null) {
            attrs.put(RemoteCredentialResolver.DEVICE_ID_ATTRIBUTE, deviceId);
        }
        when(session.getAttributes()).thenReturn(attrs);
        return session;
    }

    private static TerminalSessionService.TerminalSessionHandle mockHandle() {
        TerminalSessionService.TerminalSessionHandle handle = mock(TerminalSessionService.TerminalSessionHandle.class);
        when(handle.sessionId()).thenReturn("term_1");
        when(handle.shell()).thenReturn(new ShellDescriptor("cmd", "命令提示符", "C:\\Windows\\System32\\cmd.exe", true));
        when(handle.pid()).thenReturn(12345L);
        when(handle.cols()).thenReturn(100);
        when(handle.rows()).thenReturn(30);
        when(handle.flowWindow()).thenReturn(131_072);
        return handle;
    }

    @Test
    @DisplayName("open 首帧完成握手并返回 opened，随后二进制输入输出与控制帧正常转发")
    void fullDuplexOpenDataResizeAckAndExit() throws Exception {
        WebSocketSession session = mockSession("ws-1", "dev-1");
        TerminalSessionService.TerminalSessionHandle handle = mockHandle();
        AtomicReference<TerminalSessionService.TerminalSessionListener> listenerRef = new AtomicReference<>();

        when(sessionService.open(eq("dev-1"), any(TerminalSessionSpec.class), any()))
                .thenAnswer(invocation -> {
                    listenerRef.set(invocation.getArgument(2));
                    return handle;
                });

        handler.afterConnectionEstablished(session);
        handler.handleTextMessage(session, new TextMessage(
                "{\"type\":\"open\",\"v\":1,\"shell\":\"cmd\",\"cols\":100,\"rows\":30,\"cwd\":\"D:\\\\demo\"}"));

        ArgumentCaptor<TextMessage> textCaptor = ArgumentCaptor.forClass(TextMessage.class);
        verify(session, times(1)).sendMessage(textCaptor.capture());
        JsonNode opened = objectMapper.readTree(textCaptor.getValue().getPayload());
        assertEquals("opened", opened.path("type").asText());
        assertEquals("term_1", opened.path("sessionId").asText());
        assertEquals(12345L, opened.path("pid").asLong());
        assertEquals(131_072, opened.path("flowWindow").asInt());

        byte[] stdin = "echo hi\r\n".getBytes(StandardCharsets.UTF_8);
        handler.handleBinaryMessage(session, new BinaryMessage(stdin));
        verify(handle).write(stdin);

        handler.handleTextMessage(session, new TextMessage("{\"type\":\"resize\",\"cols\":120,\"rows\":40}"));
        verify(handle).resize(120, 40);

        handler.handleTextMessage(session, new TextMessage("{\"type\":\"ack\",\"bytes\":4096}"));
        verify(handle).ack(4096);

        byte[] stdout = "hi\r\n".getBytes(StandardCharsets.UTF_8);
        listenerRef.get().onOutput(stdout);
        ArgumentCaptor<BinaryMessage> binCaptor = ArgumentCaptor.forClass(BinaryMessage.class);
        verify(session, atLeastOnce()).sendMessage(binCaptor.capture());
        byte[] echoed = new byte[binCaptor.getValue().getPayload().remaining()];
        binCaptor.getValue().getPayload().get(echoed);
        assertArrayEquals(stdout, echoed);

        listenerRef.get().onExit(new TerminalExitInfo(0, null));
        ArgumentCaptor<TextMessage> allTextCaptor = ArgumentCaptor.forClass(TextMessage.class);
        verify(session, times(2)).sendMessage(allTextCaptor.capture());
        JsonNode exit = objectMapper.readTree(allTextCaptor.getAllValues().get(1).getPayload());
        assertEquals("exit", exit.path("type").asText());
        assertEquals(0, exit.path("exitCode").asInt());
        verify(handle).close();
        verify(session).close(CloseStatus.NORMAL);
    }

    @Test
    @DisplayName("非法协议版本返回 INVALID_HANDSHAKE 并关闭连接")
    void rejectsUnsupportedProtocolVersion() throws Exception {
        WebSocketSession session = mockSession("ws-bad", "dev-1");
        handler.afterConnectionEstablished(session);
        handler.handleTextMessage(session, new TextMessage("{\"type\":\"open\",\"v\":99,\"shell\":\"cmd\"}"));

        ArgumentCaptor<TextMessage> textCaptor = ArgumentCaptor.forClass(TextMessage.class);
        verify(session).sendMessage(textCaptor.capture());
        JsonNode err = objectMapper.readTree(textCaptor.getValue().getPayload());
        assertEquals("error", err.path("type").asText());
        assertEquals("INVALID_HANDSHAKE", err.path("code").asText());
        verify(session).close(CloseStatus.POLICY_VIOLATION);
        verify(sessionService, never()).open(any(), any(), any());
    }

    @Test
    @DisplayName("close 控制帧主动销毁会话并关闭连接")
    void closeControlFrameTerminatesSession() throws Exception {
        WebSocketSession session = mockSession("ws-close", "dev-1");
        TerminalSessionService.TerminalSessionHandle handle = mockHandle();
        when(sessionService.open(eq("dev-1"), any(TerminalSessionSpec.class), any())).thenReturn(handle);

        handler.afterConnectionEstablished(session);
        handler.handleTextMessage(session, new TextMessage("{\"type\":\"open\",\"v\":1,\"shell\":\"cmd\"}"));
        handler.handleTextMessage(session, new TextMessage("{\"type\":\"close\"}"));

        verify(handle).close();
        verify(session).close(CloseStatus.NORMAL);
        assertEquals(0, deviceRegistry.activeCount());
    }
}
