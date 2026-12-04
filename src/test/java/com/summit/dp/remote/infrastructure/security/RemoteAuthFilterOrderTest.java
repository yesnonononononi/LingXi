package com.summit.dp.remote.infrastructure.security;

import com.summit.dp.shared.config.CorsConfig;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 过滤器顺序的防回归。
 *
 * <p>{@code RemoteAuthFilter} 拒绝请求时直接写 401 并结束链路。CORS 过滤器若排在它之后，
 * 这个 401 就不带 {@code Access-Control-Allow-Origin}，浏览器不会把状态码暴露给页面 JS：
 * 客户端拿到的是一个"连不上"，而不是"凭证失效"。后果是 401 自愈与重新配对提示全部失效，
 * 用户只能靠重启应用碰运气。</p>
 *
 * <p>这条关系纯靠配置顺序成立，没有类型保证，改一个常量就能悄悄破坏，因此用断言钉住。</p>
 */
class RemoteAuthFilterOrderTest {

    @Test
    @DisplayName("RF-1 鉴权必须排在 CORS 之后，否则 401 响应不带跨域头，客户端只会看到网络错误")
    void authenticationRunsAfterCors() {
        assertTrue(RemoteAuthFilter.FILTER_ORDER > CorsConfig.CORS_FILTER_ORDER,
                "鉴权过滤器必须先让 CORS 加上跨域头再决定是否拒绝：auth=" + RemoteAuthFilter.FILTER_ORDER
                        + " cors=" + CorsConfig.CORS_FILTER_ORDER);
    }

    @Test
    @DisplayName("RF-2 鉴权应早于普通业务过滤器执行：非法请求不该先被业务逻辑处理")
    void authenticationRunsBeforeBusinessFilters() {
        assertTrue(RemoteAuthFilter.FILTER_ORDER < 0,
                "鉴权应处于过滤器链前段，实际: " + RemoteAuthFilter.FILTER_ORDER);
    }
}
