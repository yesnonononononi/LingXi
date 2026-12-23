package com.summit.lx.model.domain;

import com.summit.lx.shared.exception.ClientException;

public class ModelNoFoundException extends ClientException {
    public ModelNoFoundException(String message) {
        super(message);
    }
    public ModelNoFoundException() {
        super("未找到模型");
    }
}
