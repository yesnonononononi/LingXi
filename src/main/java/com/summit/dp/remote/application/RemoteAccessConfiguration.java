package com.summit.dp.remote.application;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** 远程接入配置绑定；密钥校验延迟到首次使用，缺目录不影响启动。 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(RemoteAccessProperties.class)
public class RemoteAccessConfiguration {
}
