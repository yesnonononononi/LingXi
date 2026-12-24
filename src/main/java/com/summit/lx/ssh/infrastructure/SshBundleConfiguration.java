package com.summit.lx.ssh.infrastructure;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** 启用 {@link BundleReleaseProperties} 配置绑定。 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(BundleReleaseProperties.class)
public class SshBundleConfiguration {
}
