package com.summit.lx.workflow.application.decision;

import com.summit.core.conf.McpConfig;
import com.summit.core.mcp.McpToolScope;
import com.summit.core.tool.ToolDefinition;
import com.summit.lx.mcp.application.service.McpService;
import com.summit.lx.mcp.application.service.McpSessionRegistry;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.workflow.infrastructure.tools.browser.BuiltinBrowserTools;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 浏览器敏感操作审批恢复时取回那次调用的工具定义。
 *
 * <p><b>为什么不能查进程级 {@code ToolRegistry}</b>：内置浏览器是宿主自建的 MCP 服务，它的工具只存在于
 * 请求作用域（{@code McpToolScope}），注册表里根本没有这些名字 —— 照文件写入审批那样查注册表，
 * 每次批准都会报「工具已不可用」。作用域按当前 MCP 配置开一次即可：连接是宿主持有的复用连接，
 * 工具定义随连接发布，取它不触发远端访问。</p>
 */
@Component
@RequiredArgsConstructor
public class ApprovedBrowserToolResolver {

    private final McpService mcpService;
    private final McpSessionRegistry mcpSessions;

    /**
     * 按模型看到的工具名取回定义。
     *
     * <p>浏览器 MCP 已停用、或该工具已不在作用域内时明确失败：这张卡批准了也跑不动，
     * 不能让用户批完才发现什么都没发生。</p>
     */
    public ToolDefinition<?> resolve(String toolName) {
        if (!BuiltinBrowserTools.isBrowserTool(toolName)) {
            throw new ClientException("审批的工具不是内置浏览器工具: " + toolName);
        }
        McpConfig config = mcpService.currentConfig();
        if (config == null) {
            throw new ClientException("内置浏览器 MCP 未启用，无法执行该审批: " + toolName);
        }
        try (McpToolScope scope = mcpSessions.openScope(config)) {
            ToolDefinition<?> tool = scope.getTool(toolName);
            if (tool == null) {
                throw new ClientException("审批的浏览器工具已不可用: " + toolName);
            }
            return tool;
        }
    }
}
