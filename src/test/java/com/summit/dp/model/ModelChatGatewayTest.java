package com.summit.dp.model;

import com.summit.core.conf.ModelConfig;
import com.summit.core.conversation.api.ChatRequestEntity;
import com.summit.core.conversation.api.ChatResponseEntity;
import com.summit.core.conversation.message.AiMessageEntity;
import com.summit.core.conversation.message.SystemMessageEntity;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.core.exception.NoSuchModelProviderException;
import com.summit.core.model.ModelProtocol;
import com.summit.core.model.ModelProvider;
import com.summit.core.model.ModelProviderRegistry;
import com.summit.core.model.chat.ChatModel;
import com.summit.dp.model.Infrastructure.model.RegistryModelChatGateway;
import com.summit.dp.model.application.service.ModelChatGateway;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** 通用同步模型调用点：按线路协议取实现与无工具消息组装。 */
class ModelChatGatewayTest {

    private final List<ModelConfig> created = new ArrayList<>();
    private final List<ModelProtocol> builders = new ArrayList<>();
    private final AtomicReference<ChatRequestEntity> captured = new AtomicReference<>();
    private final ModelChatGateway gateway;

    ModelChatGatewayTest() {
        List<ModelProvider<ChatModel>> providers = new ArrayList<>();
        for (ModelProtocol protocol : List.of(ModelProtocol.OPENAI, ModelProtocol.ANTHROPIC)) {
            providers.add(new ModelProvider<>() {
                @Override
                public ModelProtocol protocol() {
                    return protocol;
                }

                @Override
                public ChatModel create(ModelConfig config) {
                    created.add(config);
                    builders.add(protocol);
                    return request -> {
                        captured.set(request);
                        return ChatResponseEntity.builder()
                                .aiMessageEntity(AiMessageEntity.builder().text("模型输出").build()).build();
                    };
                }
            });
        }
        this.gateway = new RegistryModelChatGateway(new ModelProviderRegistry<>(providers));
    }

    @Test
    void eachProtocolResolvesToItsOwnImplementation() {
        gateway.resolve(ModelConfig.builder().protocol(ModelProtocol.ANTHROPIC).modelName("claude-3-5-sonnet").build());
        assertEquals(ModelProtocol.ANTHROPIC, builders.getLast());
        gateway.resolve(ModelConfig.builder().protocol(ModelProtocol.OPENAI).modelName("gpt-4o").build());
        assertEquals(ModelProtocol.OPENAI, builders.getLast());
    }

    @Test
    void anUnstatedProtocolFailsInsteadOfGuessingFromTheModelName() {
        assertThrows(NoSuchModelProviderException.class,
                () -> gateway.resolve(ModelConfig.builder().modelName("claude-3-5-sonnet").build()));
    }

    @Test
    void theCallerConfigurationReachesTheProviderUnchanged() {
        ModelConfig shared = ModelConfig.builder().protocol(ModelProtocol.OPENAI).modelName("text-model").build();
        gateway.resolve(shared);
        assertSame(shared, created.getLast());
    }

    @Test
    void chatSendsOnlySystemAndUserMessagesWithoutTools() {
        ModelConfig config = ModelConfig.builder().protocol(ModelProtocol.OPENAI).modelName("text-model").build();
        ChatResponseEntity response = gateway.chat(config, "系统提示", "用户内容");
        assertEquals("模型输出", response.getAiMessageEntity().text());
        ChatRequestEntity request = captured.get();
        assertEquals(List.of(), request.getTools());
        assertEquals(2, request.getMessages().size());
        assertInstanceOf(SystemMessageEntity.class, request.getMessages().getFirst());
        assertInstanceOf(UserMessageEntity.class, request.getMessages().getLast());
        assertEquals("系统提示", request.getMessages().getFirst().text());
        assertEquals("用户内容", request.getMessages().getLast().text());
    }
}
