package com.summit.dp.model.api.dto;

import com.summit.core.model.ModelProtocol;
import com.summit.dp.shared.exception.ClientException;

/** 请求里的线路协议；空表示不指定，未知值直接拒绝。 */
public final class ModelProtocols {

    private ModelProtocols() {
    }

    public static ModelProtocol parse(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String normalized = value.trim();
        for (ModelProtocol protocol : ModelProtocol.values()) {
            if (protocol.name().equalsIgnoreCase(normalized)) {
                return protocol;
            }
        }
        throw new ClientException("未知的线路协议: " + value);
    }
}
