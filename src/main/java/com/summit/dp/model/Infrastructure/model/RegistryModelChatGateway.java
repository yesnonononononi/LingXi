package com.summit.dp.model.Infrastructure.model;

import com.summit.core.conf.ModelConfig;
import com.summit.core.conversation.api.ChatRequestEntity;
import com.summit.core.conversation.api.ChatResponseEntity;
import com.summit.core.conversation.message.SystemMessageEntity;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.core.model.ModelProviderRegistry;
import com.summit.core.model.chat.ChatModel;
import com.summit.dp.model.application.service.ModelChatGateway;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 从框架的 chat provider 注册表造同步模型。
 *
 * <p>注册表按线路协议索引，配置自带协议即可取到实现：以前这里要把 {@code *-streaming} 换回同步名，
 * 那是「注册表按名字索引」的副产物，协议口径落地后不再需要。</p>
 */
@Component
@RequiredArgsConstructor
public class RegistryModelChatGateway implements ModelChatGateway {

    private final ModelProviderRegistry<ChatModel> chatModels;

    @Override
    public ChatModel resolve(ModelConfig config) {
        return chatModels.create(config);
    }

    @Override
    public ChatResponseEntity chat(ModelConfig config, String systemPrompt, String content) {
        ChatRequestEntity request = ChatRequestEntity.builder()
                .messages(List.of(
                        SystemMessageEntity.builder().text(systemPrompt).build(),
                        UserMessageEntity.from(content)))
                .tools(List.of())
                .build();
        return resolve(config).chat(request);
    }
}
