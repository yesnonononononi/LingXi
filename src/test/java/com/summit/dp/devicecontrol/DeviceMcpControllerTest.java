package com.summit.dp.devicecontrol;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.summit.dp.devicecontrol.DeviceProtocol.OnlineDeviceInfo;
import com.summit.dp.remote.application.RemoteCredentialResolver;
import com.summit.dp.remote.application.RemoteToken;
import com.summit.dp.remote.domain.model.RemoteDeviceKind;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;

import java.net.URI;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 手机控机 WS 注册表、握手鉴权与 Streamable HTTP MCP 控制器的行为测试。
 */
class DeviceMcpControllerTest {

    private ObjectMapper mapper;
    private DeviceConnectionRegistry registry;
    private DeviceMcpToolCatalog catalog;
    private DeviceMcpController controller;

    @BeforeEach
    void setUp() {
        mapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        registry = new DeviceConnectionRegistry(mapper);
        catalog = new DeviceMcpToolCatalog(registry, mapper);
        controller = new DeviceMcpController(catalog, registry);
    }

    private WebSocketSession mockSession(String id, Consumer<String> onSendText) throws Exception {
        WebSocketSession session = mock(WebSocketSession.class);
        when(session.getId()).thenReturn(id);
        when(session.isOpen()).thenReturn(true);
        doAnswer(invocation -> {
            TextMessage msg = invocation.getArgument(0);
            if (onSendText != null) {
                onSendText.accept(msg.getPayload());
            }
            return null;
        }).when(session).sendMessage(any(TextMessage.class));
        return session;
    }

    @Test
    void handshakeInterceptorValidatesTokenAndExtractsDeviceInfo() {
        RemoteCredentialResolver resolver = mock(RemoteCredentialResolver.class);
        DeviceWebSocketHandshakeInterceptor interceptor = new DeviceWebSocketHandshakeInterceptor(resolver);

        ServerHttpRequest request = mock(ServerHttpRequest.class);
        ServerHttpResponse response = mock(ServerHttpResponse.class);
        WebSocketHandler handler = mock(WebSocketHandler.class);

        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth("valid-token");
        when(request.getHeaders()).thenReturn(headers);
        when(request.getURI()).thenReturn(URI.create("http://localhost:8089/a/ws/device"));
        when(resolver.resolve("Bearer valid-token", null))
                .thenReturn(new RemoteToken("dev-1", "Pixel 9", RemoteDeviceKind.MOBILE));

        Map<String, Object> attrs = new HashMap<>();
        assertTrue(interceptor.beforeHandshake(request, response, handler, attrs));
        assertEquals("dev-1", attrs.get(DeviceWebSocketHandshakeInterceptor.DEVICE_ID_ATTR));
        assertEquals("Pixel 9", attrs.get(DeviceWebSocketHandshakeInterceptor.DEVICE_NAME_ATTR));

        when(resolver.resolve("Bearer valid-token", null)).thenReturn(null);
        assertFalse(interceptor.beforeHandshake(request, response, handler, new HashMap<>()));
    }

    @Test
    void registryHandlesHelloRpcResponseAndDetachFailure() throws Exception {
        WebSocketSession session = mockSession("ws-1", payload -> {
            try {
                JsonNode req = mapper.readTree(payload);
                String reqId = req.get("reqId").asText();
                String action = req.get("action").asText();
                if ("ui_tree".equals(action)) {
                    String respJson = mapper.writeValueAsString(Map.of(
                            "type", "RESPONSE",
                            "reqId", reqId,
                            "ok", true,
                            "data", Map.of("packageName", "com.android.settings", "nodeCount", 3)));
                    CompletableFuture.runAsync(() -> registry.handleMessage("dev-1", respJson));
                }
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });

        registry.attach("dev-1", "RMX3888", session);
        registry.handleMessage("dev-1", """
                {"type":"HELLO","accessibilityEnabled":true,"screenWidth":1080,"screenHeight":2376,"model":"RMX3888","androidVersion":"16"}
                """);

        List<OnlineDeviceInfo> devices = registry.listDevices();
        assertEquals(1, devices.size());
        assertTrue(devices.get(0).accessibilityEnabled());
        assertEquals(1080, devices.get(0).screenWidth());

        var resp = registry.invoke(null, "ui_tree", Map.of(), Duration.ofSeconds(3));
        assertTrue(resp.ok());
        assertEquals("com.android.settings", resp.data().get("packageName").asText());

        // 若旧连接实例与当前不一致，detach 不应误删新连接。
        WebSocketSession stale = mockSession("ws-old", null);
        registry.detach("dev-1", stale);
        assertEquals(1, registry.listDevices().size());

        // 多设备在线且未传 deviceId 时必须明确拒绝，避免误控错误手机。
        WebSocketSession second = mockSession("ws-2", null);
        registry.attach("dev-2", "Spare", second);
        assertThrows(IllegalStateException.class, () -> registry.invoke(null, "ui_tree", Map.of(), Duration.ofSeconds(1)));

        // 真正断开当前会话且尚有挂起请求时，挂起调用应立即异常收尾。
        WebSocketSession silent = mockSession("ws-3", null);
        registry.attach("dev-3", "Silent", silent);
        CompletableFuture<Void> callTask = CompletableFuture.runAsync(() ->
                assertThrows(IllegalStateException.class,
                        () -> registry.invoke("dev-3", "ui_tree", Map.of(), Duration.ofSeconds(5))));
        TimeUnit.MILLISECONDS.sleep(80);
        registry.detach("dev-3", silent);
        callTask.get(2, TimeUnit.SECONDS);
    }

    @Test
    @SuppressWarnings("unchecked")
    void mcpControllerHandlesLifecycleToolsListAndScreenshotCall() throws Exception {
        // 1. Notification 返回 202 Accepted
        ResponseEntity<?> notifResp = controller.handleMcp(
                mapper.readTree("""
                        {"jsonrpc":"2.0","method":"notifications/initialized"}
                        """));
        assertEquals(HttpStatus.ACCEPTED, notifResp.getStatusCode());

        // 2. initialize 返回协议版本与工具能力
        ResponseEntity<?> initResp = controller.handleMcp(
                mapper.readTree("""
                        {"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26"}}
                        """));
        assertEquals(HttpStatus.OK, initResp.getStatusCode());
        Map<String, Object> initBody = (Map<String, Object>) initResp.getBody();
        assertNotNull(initBody);
        Map<String, Object> initResult = (Map<String, Object>) initBody.get("result");
        assertEquals("2025-03-26", initResult.get("protocolVersion"));

        // 3. tools/list 返回全部 9 个手机控机工具
        ResponseEntity<?> listResp = controller.handleMcp(
                mapper.readTree("""
                        {"jsonrpc":"2.0","id":2,"method":"tools/list"}
                        """));
        Map<String, Object> listResult = (Map<String, Object>) ((Map<String, Object>) listResp.getBody()).get("result");
        List<Map<String, Object>> tools = (List<Map<String, Object>>) listResult.get("tools");
        assertEquals(9, tools.size());

        // 4. 无设备在线时调用动作工具返回 isError = true
        ResponseEntity<?> offlineResp = controller.handleMcp(
                mapper.readTree("""
                        {"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"phone_tap","arguments":{"x":100,"y":200}}}
                        """));
        Map<String, Object> offlineResult = (Map<String, Object>) ((Map<String, Object>) offlineResp.getBody()).get("result");
        assertEquals(true, offlineResult.get("isError"));

        // 5. 在线设备截屏应组装成标准 MCP image 内容块
        WebSocketSession phone = mockSession("ws-phone", payload -> {
            try {
                JsonNode req = mapper.readTree(payload);
                String reqId = req.get("reqId").asText();
                String reply = mapper.writeValueAsString(Map.of(
                        "type", "RESPONSE",
                        "reqId", reqId,
                        "ok", true,
                        "data", Map.of(
                                "mimeType", "image/jpeg",
                                "width", 720,
                                "height", 1584,
                                "base64", "ZmFrZS1qcGVn")));
                CompletableFuture.runAsync(() -> registry.handleMessage("dev-phone", reply));
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
        registry.attach("dev-phone", "RMX3888", phone);

        ResponseEntity<?> shotResp = controller.handleMcp(
                mapper.readTree("""
                        {"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"phone_screenshot","arguments":{}}}
                        """));
        Map<String, Object> shotResult = (Map<String, Object>) ((Map<String, Object>) shotResp.getBody()).get("result");
        assertEquals(false, shotResult.get("isError"));
        List<Map<String, Object>> content = (List<Map<String, Object>>) shotResult.get("content");
        assertEquals("image", content.get(0).get("type"));
        assertEquals("ZmFrZS1qcGVn", content.get(0).get("data"));
        assertEquals("image/jpeg", content.get(0).get("mimeType"));
    }
}
