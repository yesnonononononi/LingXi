package com.summit.lx.session.domain.exception;

import com.summit.lx.shared.exception.ClientException;

public class SessionNoFoundException extends ClientException {
    public SessionNoFoundException(String message) {
        super(message);
    }

    public SessionNoFoundException() {
        super("会话不存在");
    }
}
