package com.summit.lx.terminal.domain.model;

/**
 * 可供终端会话启动的本机 Shell 描述。
 *
 * @param kind      稳定标识（如 {@code pwsh}、{@code powershell}、{@code cmd}、{@code zsh}、{@code bash}）
 * @param label     界面展示名称
 * @param path      经过校验的绝对可执行文件路径
 * @param available 本机当前是否可用
 */
public record ShellDescriptor(String kind, String label, String path, boolean available) {
}
