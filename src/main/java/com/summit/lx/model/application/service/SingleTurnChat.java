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
 */
@Component
@RequiredArgsConstructor
public class SingleTurnChat {

    private final ModelGateway modelGateway;

    /**
     * @param config       这次调用要用的文本模型连接
     * @param systemPrompt 系统提示词
     * @param content      用户内容
     * @return 模型响应；finishReason 等判断交给调用方
     */
    public ChatResponseEntity call(TextModelConfig config, String systemPrompt, String content) {
        return callWithHeaders(config, systemPrompt, content, Map.of());
    }

    /**
     * @param config         这次调用要用的文本模型连接
     * @param systemPrompt   系统提示词
     * @param content        用户内容
     * @param requestHeaders 本次调用的动态请求头（可空）
     * @return 模型响应；finishReason 等判断交给调用方
     */
    public ChatResponseEntity callWithHeaders(TextModelConfig config, String systemPrompt, String content,
                                              Map<String, String> requestHeaders) {
        return callWithHeaders(config, List.of(
                SystemMessageEntity.builder().text(systemPrompt).build(),
                UserMessageEntity.from(content)), requestHeaders);
    }

    /**
     * @param config   这次调用要用的文本模型连接
     * @param messages 完整消息列表（含系统提示、历史轮次与本轮提问）
     * @return 模型响应；finishReason 等判断交给调用方
     */
    public ChatResponseEntity call(TextModelConfig config, List<Message> messages) {
        return callWithHeaders(config, messages, Map.of());
    }

    /**
     * @param config         这次调用要用的文本模型连接
     * @param messages       完整消息列表（含系统提示、历史轮次与本轮提问）
     * @param requestHeaders 本次调用的动态请求头（可空）
     * @return 模型响应；finishReason 等判断交给调用方
     */
    public ChatResponseEntity callWithHeaders(TextModelConfig config, List<Message> messages,
                                              Map<String, String> requestHeaders) {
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
