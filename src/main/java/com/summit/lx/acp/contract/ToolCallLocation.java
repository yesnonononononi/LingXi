package com.summit.lx.acp.contract;

/**
 * ACP {@code tool_call.locations} 项：本工具调用影响到的文件位置。
 *
 * <p>{@code path} 原样来自工具入参（可能是相对路径），由桥按会话 {@code cwd} 归一成绝对路径 ——
 * 只有 ACP 线上那一层知道 cwd，后端 mapper 不为此多查一次会话。</p>
 *
 * @param path 文件路径
 * @param line 1 基行号；无行意义的工具为空
 */
public record ToolCallLocation(String path, Integer line) {
}
