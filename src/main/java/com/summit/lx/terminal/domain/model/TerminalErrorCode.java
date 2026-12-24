package com.summit.lx.terminal.domain.model;

/** 终端 WebSocket 控制面结构化错误码。 */
public enum TerminalErrorCode {
    INVALID_HANDSHAKE,
    INVALID_FRAME,
    SHELL_NOT_FOUND,
    SESSION_LIMIT_EXCEEDED,
    SPAWN_FAILED,
    SESSION_NOT_OPEN,
    /** 后端正在停机，暂不接受新会话。 */
    SERVICE_UNAVAILABLE,
    INTERNAL_ERROR
}
