package com.summit.dp.model;

import com.summit.core.model.ModelProtocol;
import com.summit.dp.model.application.command.ModelConfigCommand;
import com.summit.dp.model.application.service.ModelServiceImpl;
import com.summit.dp.model.domain.model.ModelCapability;
import com.summit.dp.model.domain.model.ModelConfig;
import com.summit.dp.model.domain.repo.ModelConfigRepository;
import com.summit.dp.provider.application.service.ProviderConfigService;
import com.summit.dp.provider.application.vo.ProviderConfigVO;
import com.summit.dp.shared.exception.ClientException;
import com.summit.harness.springbootautoconfigure.properties.agent.AgentChatProperties;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 模型端点来源的两条口径：跟随提供商时实时解析、显式覆盖时用模型自己的值。
 *
 * <p>跟随不落副本是这个行为唯一的意义 —— 提供商改地址后模型必须跟上，
 * 否则每改一次提供商都要回头追一遍该提供商下的所有模型。</p>
 */
class ProviderEndpointFollowTest {

    private static final long MODEL_ID = 1L;
    private static final long PROVIDER_ID = 7L;

    private final ModelConfigRepository repository = mock(ModelConfigRepository.class);
    private final ProviderConfigService providers = mock(ProviderConfigService.class);
    private final ModelServiceImpl service = new ModelServiceImpl(repository, providers, new AgentChatProperties());

    @Test
    void followingModelResolvesTheProviderEndpointOnEveryRequest() {
        ModelConfig model = new ModelConfig(MODEL_ID, null, "key", "deepseek-chat", null, PROVIDER_ID, false, false);
        when(repository.findById(MODEL_ID)).thenReturn(Optional.of(model));
        when(providers.findView(PROVIDER_ID)).thenReturn(Optional.of(provider("https://a.invalid/v1")));

        assertTrue(model.isFollowingProviderEndpoint());
        assertEquals("https://a.invalid/v1/chat/completions", service.runtimeConfig(MODEL_ID, null).getBaseUrl());

        // 提供商改地址：模型不用重新保存，下一次运行时就跟上了。
        when(providers.findView(PROVIDER_ID)).thenReturn(Optional.of(provider("https://b.invalid/v2")));
        assertEquals("https://b.invalid/v2/chat/completions", service.runtimeConfig(MODEL_ID, null).getBaseUrl());
    }

    @Test
    void anthropicFollowingModelRequestsTheMessagesEndpoint() {
        ModelConfig model = new ModelConfig(MODEL_ID, null, "key", "claude-3-5-sonnet", null, PROVIDER_ID, false, false);
        model.changeProtocol(ModelProtocol.ANTHROPIC);
        when(repository.findById(MODEL_ID)).thenReturn(Optional.of(model));
        when(providers.findView(PROVIDER_ID)).thenReturn(Optional.of(provider("https://a.invalid/v1")));

        assertEquals("https://a.invalid/v1/messages", service.runtimeConfig(MODEL_ID, null).getBaseUrl());
    }

    @Test
    void explicitEndpointOverridesTheProvider() {
        ModelConfig model = new ModelConfig(MODEL_ID, "https://mine.invalid/proxy", "key", "m", null, PROVIDER_ID, false, false);
        when(repository.findById(MODEL_ID)).thenReturn(Optional.of(model));
        when(providers.findView(PROVIDER_ID)).thenReturn(Optional.of(provider("https://a.invalid/v1")));

        assertFalse(model.isFollowingProviderEndpoint());
        assertEquals("https://mine.invalid/proxy", service.runtimeConfig(MODEL_ID, null).getBaseUrl());
    }

    @Test
    void followingWithoutAProviderAddressIsRejectedInsteadOfSilentlyFailing() {
        when(providers.findAllViews()).thenReturn(java.util.List.of(provider("  ")));
        when(providers.findView(PROVIDER_ID)).thenReturn(Optional.of(provider("  ")));
        assertThrows(ClientException.class, () -> service.add(new ModelConfigCommand(
                null, "m", "", "key", false, PROVIDER_ID, false, ModelCapability.CHAT, null)));
    }

    private static ProviderConfigVO provider(String baseUrl) {
        String trimmed = baseUrl == null ? null : baseUrl.trim();
        boolean usable = trimmed != null && !trimmed.isEmpty();
        return ProviderConfigVO.builder().id(PROVIDER_ID).name("提供商").baseUrl(trimmed)
                .chatEndpoint(usable ? trimmed + "/chat/completions" : trimmed)
                .messagesEndpoint(usable ? trimmed + "/messages" : trimmed)
                .build();
    }
}
