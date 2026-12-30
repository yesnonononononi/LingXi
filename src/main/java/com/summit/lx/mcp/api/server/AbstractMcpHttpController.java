package com.summit.lx.mcp.api.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.summit.lx.mcp.application.port.McpServerProvider;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

/**
 * 后端内置 HTTP MCP 服务的抽象控制器基座。
 *
 * <p>统一承载 {@code POST} / {@code GET} / {@code DELETE} 路由样板并委托给 {@link McpHttpProtocolHandler}，
 * 具体业务端点只需继承本类并声明 {@code @RestController} 与 {@code @RequestMapping} 路径即可。</p>
 *
 * @param <C> 鉴权通过后还原出的业务执行上下文类型
 */
public abstract class AbstractMcpHttpController<C> {

    private final McpHttpProtocolHandler protocolHandler;
    private final McpServerProvider<C> provider;

    protected AbstractMcpHttpController(McpHttpProtocolHandler protocolHandler,
                                        McpServerProvider<C> provider) {
        this.protocolHandler = protocolHandler;
        this.provider = provider;
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> handleJsonRpc(HttpServletRequest request,
                                                @RequestBody(required = false) JsonNode body) {
        return protocolHandler.handlePost(request, body, provider);
    }

    @GetMapping
    public ResponseEntity<String> handleGet(HttpServletRequest request) {
        return protocolHandler.handleUnsupported(request, provider);
    }

    @DeleteMapping
    public ResponseEntity<String> handleDelete(HttpServletRequest request) {
        return protocolHandler.handleUnsupported(request, provider);
    }
}
