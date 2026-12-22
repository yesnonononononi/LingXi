package com.summit.dp.model;

import com.summit.dp.model.infrastructure.config.ChatModelProperties;

import java.time.Duration;

/** 测试用的连接默认参数：与 application.yaml 同值（120s、开启前缀缓存）。 */
public final class ChatModelPropertiesTestSupport {

    private ChatModelPropertiesTestSupport() {
    }

    public static ChatModelProperties defaults() {
        return new ChatModelProperties(Duration.ofSeconds(120), true, null, false);
    }
}
