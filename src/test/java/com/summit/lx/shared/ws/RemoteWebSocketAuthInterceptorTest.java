package com.summit.lx.shared.ws;

import com.summit.lx.remote.application.RemoteAccessProperties;
import com.summit.lx.remote.application.RemoteCredentialResolver;
import com.summit.lx.remote.application.RemoteToken;
import com.summit.lx.remote.application.WsTicketService;
import com.summit.lx.remote.domain.model.RemoteDevice;
import com.summit.lx.remote.domain.model.RemoteDeviceKind;
import com.summit.lx.remote.domain.repo.RemoteDeviceRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.socket.WebSocketHandler;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RemoteWebSocketAuthInterceptorTest {

    private static RemoteAccessProperties properties(boolean enabled) {
        return new RemoteAccessProperties(enabled, null, null, null, null, null, null);
    }

    @Test
    @DisplayName("承接过滤器已写入的设备身份，不重复消费一次性票据")
    void reusesServletDeviceAttributeWithoutReconsumingTicket() {
        WsTicketService ticketService = new WsTicketService();
        WsTicketService.IssuedTicket issued = ticketService.issue("dev-1", WsTicketService.SCOPE_TERMINAL);
        RemoteDeviceRepository repo = mock(RemoteDeviceRepository.class);
        when(repo.findById("dev-1")).thenReturn(Optional.of(
                new RemoteDevice("dev-1", "Desktop", RemoteDeviceKind.DESKTOP, "pk", "fp", Instant.now())));
        RemoteCredentialResolver resolver = new RemoteCredentialResolver(null, repo, ticketService);
        RemoteWebSocketAuthInterceptor interceptor = new RemoteWebSocketAuthInterceptor(resolver, properties(true));

        MockHttpServletRequest servletReq = new MockHttpServletRequest("GET", "/ws/terminal");
        servletReq.setQueryString("ws_ticket=" + issued.ticket());
        servletReq.setAttribute(RemoteCredentialResolver.DEVICE_ID_ATTRIBUTE, "dev-1");
        MockHttpServletResponse servletRes = new MockHttpServletResponse();

        Map<String, Object> attrs = new HashMap<>();
        boolean allowed = interceptor.beforeHandshake(
                new ServletServerHttpRequest(servletReq),
                new ServletServerHttpResponse(servletRes),
                mock(WebSocketHandler.class),
                attrs);

        assertTrue(allowed);
        assertEquals("dev-1", attrs.get(RemoteCredentialResolver.DEVICE_ID_ATTRIBUTE));
        // 确认拦截器没有二次消费票据
        assertEquals("dev-1", ticketService.consume(issued.ticket(), WsTicketService.SCOPE_TERMINAL));
    }

    @Test
    @DisplayName("未经过过滤器时回退消费 ws_ticket；无效或被撤销设备返回 401")
    void fallbackConsumesTicketAndRejectsInvalid() {
        WsTicketService ticketService = new WsTicketService();
        RemoteDeviceRepository repo = mock(RemoteDeviceRepository.class);
        when(repo.findById("dev-1")).thenReturn(Optional.of(
                new RemoteDevice("dev-1", "Desktop", RemoteDeviceKind.DESKTOP, "pk", "fp", Instant.now())));
        RemoteCredentialResolver resolver = new RemoteCredentialResolver(null, repo, ticketService);
        RemoteWebSocketAuthInterceptor interceptor = new RemoteWebSocketAuthInterceptor(resolver, properties(true));

        WsTicketService.IssuedTicket issued = ticketService.issue("dev-1", WsTicketService.SCOPE_TERMINAL);
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/ws/terminal");
        req.setQueryString("ws_ticket=" + issued.ticket());
        MockHttpServletResponse res = new MockHttpServletResponse();
        Map<String, Object> attrs = new HashMap<>();

        assertTrue(interceptor.beforeHandshake(
                new ServletServerHttpRequest(req),
                new ServletServerHttpResponse(res),
                mock(WebSocketHandler.class),
                attrs));
        assertEquals("dev-1", attrs.get(RemoteCredentialResolver.DEVICE_ID_ATTRIBUTE));

        // 同一票据再次握手必须返回 401
        MockHttpServletResponse secondRes = new MockHttpServletResponse();
        assertFalse(interceptor.beforeHandshake(
                new ServletServerHttpRequest(req),
                new ServletServerHttpResponse(secondRes),
                mock(WebSocketHandler.class),
                new HashMap<>()));
        assertEquals(HttpStatus.UNAUTHORIZED.value(), secondRes.getStatus());
    }

    @Test
    @DisplayName("关闭接入层时直接放行")
    void disabledRemoteAccessAllowsHandshake() {
        RemoteCredentialResolver resolver = mock(RemoteCredentialResolver.class);
        RemoteWebSocketAuthInterceptor interceptor = new RemoteWebSocketAuthInterceptor(resolver, properties(false));
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/ws/terminal");
        MockHttpServletResponse res = new MockHttpServletResponse();

        assertTrue(interceptor.beforeHandshake(
                new ServletServerHttpRequest(req),
                new ServletServerHttpResponse(res),
                mock(WebSocketHandler.class),
                new HashMap<>()));
        verifyNoInteractions(resolver);
    }
}
