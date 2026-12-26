package com.summit.lx.model.application.service;

import com.summit.core.conf.TextModelConfig;
import com.summit.core.conversation.api.ChatRequestEntity;
import com.summit.core.conversation.api.ChatResponseEntity;
import com.summit.core.conversation.message.Message;
import com.summit.core.conversation.message.SystemMessageEntity;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.core.model.ModelGateway;
import com.summit.core.model.command.ModelChatCommand;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * 业务侧的一次性文本调用：无工具、给定消息列表，走框架网关。
 *
 * <p>路由、重试、中断与用量结算都在框架网关与 invoker 里，这里只负责把业务要问的话组装成
 * {@link ModelChatCommand}。包含「问 AI」、提示词优化、指令预测、会话命名、记忆沉淀在内的所有旁路调用
 * 都从这里出去，模型由调用方按自己的设置选好。</p>
 *
 * <p><b>请求头分两半，缺一半都不算接通</b>：静态头随 {@code TextModelConfig} 冻结在连接里；
 * 旁路模型配的动态头（含 {@code {{sessionId}}} 等占位符）由调用方按本次调用的会话上下文渲染后
 * 经 {@code requestHeaders} 传入 —— 这里不猜上下文，也不替调用方渲染。</p>
 */
@Component
@RequiredArgsConstructor
public class SingleTurnChat {

    private final ModelGateway modelGateway;

    /**
     * @param config         这次调用要用的文本模型连接
     * @param requestHeaders 本次调用的动态请求头（空表示这条连接没有动态头）
     * @param systemPrompt   系统提示词
     * @param content        用户内容
     * @return 模型响应；finishReason 等判断交给调用方
     */
    public ChatResponseEntity call(TextModelConfig config, Map<String, String> requestHeaders,
                                   String systemPrompt, String content) {
        return call(config, requestHeaders, List.of(
                SystemMessageEntity.builder().text(systemPrompt).build(),
                UserMessageEntity.from(content)));
    }

    /**
     * @param config         这次调用要用的文本模型连接
     * @param requestHeaders 本次调用的动态请求头（空表示这条连接没有动态头）
     * @param messages       完整消息列表（含系统提示、历史轮次与本轮提问）
     * @return 模型响应；finishReason 等判断交给调用方
     */
    public ChatResponseEntity call(TextModelConfig config, Map<String, String> requestHeaders,
                                   List<Message> messages) {
        Map<String, String> headers = requestHeaders == null ? Map.of() : requestHeaders;
        ChatRequestEntity request = ChatRequestEntity.builder()
                .messages(messages)
                .tools(List.of())
                .headers(headers)
                .build();
        try {
            return modelGateway.invoke(config, ModelChatCommand.class,
                    () -> ModelChatCommand.builder().chatRequest(request).requestHeaders(headers).build());
        } catch (RuntimeException error) {
            throw error;
        } catch (Exception error) {
            throw new IllegalStateException("单轮文本调用失败", error);
        }
    }
}
