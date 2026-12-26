package com.summit.lx.workflow.api.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.summit.lx.mcp.server.McpHttpProtocolHandler;
import com.summit.lx.workflow.application.acp.ExternalTeamMcpRegistry;
import com.summit.lx.workflow.application.acp.ExternalTeamMcpService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 外部 ACP 团队指挥者的本机回环 HTTP MCP 回调端点。
 *
 * <p>仅承担 HTTP 路由接入，协议分发与诊断日志委托给 {@link McpHttpProtocolHandler}，
 * 业务鉴权与团队工具执行委托给 {@link ExternalTeamMcpService}。</p>
 */
@RestController
@RequestMapping(ExternalTeamMcpRegistry.ENDPOINT_PATH)
public class ExternalTeamMcpController {

    private final McpHttpProtocolHandler protocolHandler;
    private final ExternalTeamMcpService teamMcpService;

    public ExternalTeamMcpController(McpHttpProtocolHandler protocolHandler,
                                     ExternalTeamMcpService teamMcpService) {
        this.protocolHandler = protocolHandler;
        this.teamMcpService = teamMcpService;
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> handleJsonRpc(HttpServletRequest request,
                                                @RequestBody(required = false) JsonNode body) {
        return protocolHandler.handlePost(request, body, teamMcpService);
    }

    @GetMapping
    public ResponseEntity<String> handleGet(HttpServletRequest request) {
        return protocolHandler.handleUnsupported(request, teamMcpService);
    }

    @DeleteMapping
    public ResponseEntity<String> handleDelete(HttpServletRequest request) {
        return protocolHandler.handleUnsupported(request, teamMcpService);
    }
}
