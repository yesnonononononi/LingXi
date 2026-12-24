package com.summit.lx.terminal.application;

import com.summit.lx.terminal.domain.model.TerminalErrorCode;

/** 携带结构化错误码的终端业务异常。 */
public class TerminalOperationException extends RuntimeException {

    private final TerminalErrorCode code;

    public TerminalOperationException(TerminalErrorCode code, String message) {
        super(message);
        this.code = code;
    }

    public TerminalOperationException(TerminalErrorCode code, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
    }

    public TerminalErrorCode code() {
        return code;
    }
}
