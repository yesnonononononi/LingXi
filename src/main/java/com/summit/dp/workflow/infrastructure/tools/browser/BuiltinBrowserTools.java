package com.summit.dp.workflow.infrastructure.tools.browser;

import com.summit.dp.mcp.infrastructure.McpToolNaming;

/**
 * 内置浏览器 MCP 工具名的单一口径。
 *
 * <p>审批策略按工具名判「这是不是内置浏览器」，恢复时又按同一个前缀取回工具定义；
 * 两处各写一遍前缀字面量时，服务改了记录名就会出现「策略弹了卡、批准后取不到工具」这种
 * 两边不一致的链路。前缀本身只由 {@link McpToolNaming#buildPrefix(String)} 生成，
 * 与模型实际看到的工具名同源。</p>
 */
public final class BuiltinBrowserTools {

    /** 内置浏览器宿主服务的记录名（与前端 {@code BROWSER_MCP_SERVER_NAME} 同值）。 */
    public static final String SERVER_NAME = "lingxi-browser";

    /** 模型看到的工具名前缀：{@code mcp_lingxi-browser_}。 */
    private static final String PREFIX = McpToolNaming.buildPrefix(SERVER_NAME);

    private BuiltinBrowserTools() {
    }

    /** 该工具是否由内置浏览器 MCP 提供。 */
    public static boolean isBrowserTool(String toolName) {
        return toolName != null && toolName.startsWith(PREFIX);
    }

    /** 去掉前缀后的工具短名（如 {@code browser_fill}）；调用方须先确认 {@link #isBrowserTool}。 */
    public static String shortName(String toolName) {
        return toolName.substring(PREFIX.length());
    }
}
