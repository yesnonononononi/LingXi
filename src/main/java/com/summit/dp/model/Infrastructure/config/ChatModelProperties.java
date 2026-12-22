package com.summit.dp.model.infrastructure.config;

import com.summit.dp.model.application.vo.PromptCacheOptions;
import lombok.Getter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * 请求级对话模型连接的默认参数（启动期绑定，改值需改 yaml 并重启）。
 *
 * <p>连接本身（协议、端点、模型名、密钥）来自模型配置，随每次请求下发；框架不再持有任何应用级
 * 模型配置，因此「每次建连都要继承的行为参数」只能由业务给出。这里只放这类参数，
 * 不放 max-tokens、思考强度等由用户设置（{@code user_configs}）决定的值。</p>
 */
@Getter
@Component
public class ChatModelProperties {

    /** 单次对话请求的超时；请求级配置会独立建客户端，不显式继承就会落回 SDK 默认值。 */
    private final Duration timeout;
    /** Anthropic 前缀缓存三项：不开则 cache_read_input_tokens 恒为 0，对 OpenAI 协议无影响。 */
    private final boolean promptCache;
    private final String promptCacheTtl;
    private final boolean promptCacheConversation;

    public ChatModelProperties(
            @Value("${lingxi.model.chat.timeout:60s}") Duration timeout,
            @Value("${lingxi.model.chat.prompt-cache:true}") boolean promptCache,
            @Value("${lingxi.model.chat.prompt-cache-ttl:#{null}}") String promptCacheTtl,
            @Value("${lingxi.model.chat.prompt-cache-conversation:false}") boolean promptCacheConversation) {
        this.timeout = timeout;
        this.promptCache = promptCache;
        this.promptCacheTtl = promptCacheTtl;
        this.promptCacheConversation = promptCacheConversation;
    }

    /** 缓存三项与 AnthropicOptions 同形，只带缓存语义，思考模式仍由框架按 reasoningEffort 推断。 */
    public PromptCacheOptions promptCacheOptions() {
        return new PromptCacheOptions(promptCache, promptCacheTtl, promptCacheConversation);
    }
}
