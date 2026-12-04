package com.summit.dp.shared.config;

import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;

import java.util.Collections;

/**
 * 跨域资源共享 (CORS) 配置。
 *
 * <p>放行桌面端客户端 (Electron / 本地协议 / 跨域端口) 的所有请求与 SSE 流式长连接。</p>
 *
 * <p><b>顺序是这里的关键，不能靠默认值</b>：{@code RemoteAuthFilter} 会对未通过鉴权的
 * 请求直接写 401 并结束链路。CORS 过滤器若排在它之后，这个 401 就不带
 * {@code Access-Control-Allow-Origin}，浏览器不会把状态码暴露给页面 JS ——
 * 客户端看到的是一个"连不上"，而不是"凭证失效"，于是 401 自愈与重新配对提示全部失效。
 * 因此 CORS 必须最先执行（{@link Ordered#HIGHEST_PRECEDENCE}），让每个响应（含错误响应）
 * 都带上跨域头。</p>
 *
 * <p>这里显式注册过滤器并限定 URL 模式，而不是只暴露 {@code CorsFilter} bean：
 * Boot 对后者也会自动注册，两处并存会出现同一个过滤器跑两遍。</p>
 */
@Configuration
public class CorsConfig {

    /** 比鉴权过滤器更早：任何响应（含 401）都要带上跨域头。 */
    public static final int CORS_FILTER_ORDER = Ordered.HIGHEST_PRECEDENCE;

    @Bean
    public FilterRegistrationBean<CorsFilter> corsFilter() {
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowCredentials(true);
        config.setAllowedOriginPatterns(Collections.singletonList("*"));
        config.addAllowedHeader("*");
        config.addAllowedMethod("*");
        config.setMaxAge(3600L);
        source.registerCorsConfiguration("/**", config);

        FilterRegistrationBean<CorsFilter> registration = new FilterRegistrationBean<>(new CorsFilter(source));
        registration.setOrder(CORS_FILTER_ORDER);
        registration.addUrlPatterns("/*");
        return registration;
    }
}
