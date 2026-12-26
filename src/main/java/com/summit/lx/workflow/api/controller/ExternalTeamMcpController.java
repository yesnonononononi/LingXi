package com.summit.lx.workflow.api.controller;

import com.summit.lx.mcp.infrastructure.server.AbstractMcpHttpController;
import com.summit.lx.mcp.infrastructure.server.McpHttpProtocolHandler;
import com.summit.lx.workflow.application.acp.ExternalTeamMcpRegistry;
import com.summit.lx.workflow.application.acp.ExternalTeamMcpRegistry.TeamMcpBinding;
import com.summit.lx.workflow.application.acp.ExternalTeamMcpService;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 外部 ACP 团队指挥者的本机回环 HTTP MCP 回调端点。
 *
 * <p>继承 {@link AbstractMcpHttpController} 复用统一 HTTP 路由与协议基座，
 * 业务鉴权与团队工具执行由 {@link ExternalTeamMcpService} 提供。</p>
 */
@RestController
@RequestMapping(ExternalTeamMcpRegistry.ENDPOINT_PATH)
public class ExternalTeamMcpController extends AbstractMcpHttpController<TeamMcpBinding> {

    public ExternalTeamMcpController(McpHttpProtocolHandler protocolHandler,
                                     ExternalTeamMcpService teamMcpService) {
        super(protocolHandler, teamMcpService);
    }
}
