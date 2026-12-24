package com.summit.lx.terminal.domain.model;

/**
 * 终端子进程退出信息。
 *
 * @param exitCode 退出码（未知时为 {@code null}）
 * @param signal   退出信号（Windows 或未知时为 {@code null}）
 */
public record TerminalExitInfo(Integer exitCode, String signal) {
}
