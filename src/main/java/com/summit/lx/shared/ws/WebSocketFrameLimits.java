package com.summit.lx.shared.ws;

import jakarta.servlet.ServletContext;
import jakarta.websocket.server.ServerContainer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.stereotype.Component;
import org.springframework.web.context.ServletContextAware;

/**
 * Servlet WebSocket 容器的文本与二进制帧缓冲上限。
 *
 * <p>取值与时机同 Spring 的 {@code ServletServerContainerFactoryBean}（同样是
 * {@code ServletContextAware} 在容器初始化时往 {@link ServerContainer} 写上限），
 * 区别只在没有容器时不做任何事：MockMvc 全容器测试的模拟 {@code ServletContext} 里没有
 * {@code jakarta.websocket.server.ServerContainer}，那种上下文本就没有可配置的对象，
 * 而原类会在这里抛异常把整张容器拖垮。</p>
 */
@Slf4j
@Component
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class WebSocketFrameLimits implements ServletContextAware, InitializingBean {

    /** 单条文本控制帧缓冲上限（128KB）。 */
    static final int MAX_TEXT_MESSAGE_BUFFER_SIZE = 128 * 1024;
    /** 单条二进制数据帧缓冲上限（256KB）。 */
    static final int MAX_BINARY_MESSAGE_BUFFER_SIZE = 256 * 1024;

    private ServletContext servletContext;

    @Override
    public void setServletContext(ServletContext servletContext) {
        this.servletContext = servletContext;
    }

    @Override
    public void afterPropertiesSet() {
        Object attribute = servletContext == null ? null : servletContext.getAttribute(ServerContainer.class.getName());
        if (!(attribute instanceof ServerContainer container)) {
            log.info("当前 ServletContext 没有 WebSocket 容器，跳过帧缓冲上限配置");
            return;
        }
        container.setDefaultMaxTextMessageBufferSize(MAX_TEXT_MESSAGE_BUFFER_SIZE);
        container.setDefaultMaxBinaryMessageBufferSize(MAX_BINARY_MESSAGE_BUFFER_SIZE);
    }
}
