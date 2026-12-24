package com.summit.lx.remote.api.controller;

import com.summit.ddd.application.vo.Result;
import com.summit.lx.remote.application.RemoteCredentialResolver;
import com.summit.lx.remote.application.WsTicketService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

/**
 * WebSocket 建连一次性票据接口。
 *
 * <p>本接口本身受 {@code RemoteAuthFilter} Bearer 鉴权保护（不加入匿名路径）。</p>
 */
@RestController
@RequestMapping("/remote")
@Tag(name = "远程接入接口", description = "WebSocket 一次性建连票据")
public class WsTicketController {

    private final WsTicketService ticketService;

    public WsTicketController(WsTicketService ticketService) {
        this.ticketService = ticketService;
    }

    @Operation(summary = "签发 WebSocket 一次性建连票据")
    @PostMapping("/ws-ticket")
    public Result<WsTicketVO> issue(
            @RequestBody(required = false) WsTicketRequest request,
            @RequestAttribute(name = RemoteCredentialResolver.DEVICE_ID_ATTRIBUTE, required = false) String deviceId) {
        String scope = request == null || request.scope() == null || request.scope().isBlank()
                ? WsTicketService.SCOPE_TERMINAL
                : request.scope().trim();
        WsTicketService.IssuedTicket issued = ticketService.issue(deviceId, scope);
        return Result.success(new WsTicketVO(issued.ticket(), issued.expiresAt(), issued.expiresInSeconds()));
    }

    /**
     * 票据申请请求体。
     *
     * @param scope 目标端点作用域（默认 {@code terminal}）
     */
    public record WsTicketRequest(String scope) {
    }

    /**
     * 票据签发响应。
     *
     * @param ticket           一次性票据串
     * @param expiresAt        过期时刻
     * @param expiresInSeconds 有效秒数
     */
    public record WsTicketVO(String ticket, Instant expiresAt, long expiresInSeconds) {
    }
}
