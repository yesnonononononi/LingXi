package com.summit.lx.remote.application;

import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.terminal.api.TerminalWebSocketRegistrar;
import com.summit.lx.workflow.infrastructure.stream.AgentWebSocketConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class WsTicketServiceTest {

    @Test
    @DisplayName("票据一次性消费且作用域必须匹配")
    void ticketIsSingleUseAndScopeBound() {
        WsTicketService service = new WsTicketService();

        WsTicketService.IssuedTicket issued = service.issue("device-1", WsTicketService.SCOPE_TERMINAL);
        assertNotNull(issued.ticket());
        assertFalse(issued.ticket().isBlank());
        assertEquals(30L, issued.expiresInSeconds());

        // 错误作用域不匹配，但票据被原子销毁防止猜测重放
        assertNull(service.consume(issued.ticket(), WsTicketService.SCOPE_AGENT));
        assertNull(service.consume(issued.ticket(), WsTicketService.SCOPE_TERMINAL));

        WsTicketService.IssuedTicket valid = service.issue("device-1", WsTicketService.SCOPE_TERMINAL);
        assertEquals("device-1", service.consume(valid.ticket(), WsTicketService.SCOPE_TERMINAL));
        assertNull(service.consume(valid.ticket(), WsTicketService.SCOPE_TERMINAL), "票据二次消费必须失败");
    }

    @Test
    @DisplayName("过期票据不可消费")
    void expiredTicketIsRejected() {
        AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-01-01T00:00:00Z"));
        Clock clock = new Clock() {
            @Override
            public ZoneOffset getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return now.get();
            }
        };
        WsTicketService service = new WsTicketService(clock, Duration.ofSeconds(10));
        WsTicketService.IssuedTicket issued = service.issue("device-1", WsTicketService.SCOPE_TERMINAL);

        now.set(now.get().plusSeconds(11));
        assertNull(service.consume(issued.ticket(), WsTicketService.SCOPE_TERMINAL));
    }

    @Test
    @DisplayName("非法作用域被拒绝，在途票据达到上限后拒绝新申请")
    void invalidScopeAndCapacityLimit() {
        WsTicketService service = new WsTicketService();
        assertThrows(ClientException.class, () -> service.issue("device-1", "unknown"));
        assertThrows(ClientException.class, () -> service.issue("device-1", " "));

        for (int i = 0; i < WsTicketService.MAX_OUTSTANDING_TICKETS; i++) {
            service.issue("device-" + i, WsTicketService.SCOPE_TERMINAL);
        }
        assertThrows(ClientException.class, () -> service.issue("overflow", WsTicketService.SCOPE_TERMINAL));
    }

    @Test
    @DisplayName("路径到作用域映射与各端点注册器声明的路径逐一对齐")
    void scopeForPathMatchesWhitelist() {
        // 端点路径只有注册器那一份真源：路径被改时这里一并变红，避免票据作用域静默失配。
        assertEquals(WsTicketService.SCOPE_TERMINAL, WsTicketService.scopeForPath(TerminalWebSocketRegistrar.ENDPOINT));
        assertEquals(WsTicketService.SCOPE_AGENT, WsTicketService.scopeForPath(AgentWebSocketConfig.ENDPOINT));
        assertNull(WsTicketService.scopeForPath("/ws/other"));
        assertNull(WsTicketService.scopeForPath(null));
    }
}
