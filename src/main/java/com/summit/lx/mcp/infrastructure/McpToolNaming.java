package com.summit.lx.mcp.infrastructure;

/** 两种连接生命周期保持同一工具名，避免切换工作区后工具标识变化。 */
public final class McpToolNaming {
    private McpToolNaming() { }
    /** 工具名前缀（单一口径）：{@code mcp_<服务名>_}，名字为空时只有 {@code mcp_}。 */
    public static String buildPrefix(String serverName) {
        String sanitized = serverName == null ? "" : serverName.replaceAll("[^A-Za-z0-9_-]", "_");
        return sanitized.isEmpty() ? "mcp_" : "mcp_" + sanitized + "_";
    }
}
