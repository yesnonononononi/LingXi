package com.summit.dp.remote.application;

import com.summit.dp.remote.infrastructure.security.RemoteAuthFilter;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 远程接入配置绑定；密钥校验延迟到首次使用，缺目录不影响启动。 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(RemoteAccessProperties.class)
public class RemoteAccessConfiguration {

    /**
     * 显式注册鉴权过滤器并固定顺序。
     *
     * <p>{@code @Component} 让容器自动注册时，{@code Ordered} 常量不会被采用；
     * 而顺序在这里是正确性的一部分：鉴权必须在 CORS 之后执行，否则拒绝响应不带跨域头，
     * 浏览器不会把 401 暴露给页面，客户端只能报"连不上"。</p>
     *
     * <p>与 {@code RemoteAuthFilter} 上的 {@code @ConditionalOnProperty} 同一开关：
     * {@code lingxi.remote.enabled=false} 时整个接入层不装配。</p>
     */
    @Bean
    @ConditionalOnProperty(prefix = "lingxi.remote", name = "enabled", havingValue = "true", matchIfMissing = true)
    public FilterRegistrationBean<RemoteAuthFilter> remoteAuthFilterRegistration(RemoteCredentialResolver credentials) {
        FilterRegistrationBean<RemoteAuthFilter> registration =
                new FilterRegistrationBean<>(new RemoteAuthFilter(credentials));
        registration.setOrder(RemoteAuthFilter.FILTER_ORDER);
        registration.addUrlPatterns("/*");
        return registration;
    }
}
