package com.summit.dp.model;

import com.summit.core.model.ModelProtocol;
import com.summit.dp.model.application.service.ModelServiceImpl;
import com.summit.dp.model.application.vo.PromptCacheOptions;
import com.summit.dp.model.application.vo.RuntimeModel;
import com.summit.dp.model.domain.model.ModelCapability;
import com.summit.dp.model.domain.model.ModelConfig;
import com.summit.dp.model.domain.repo.ModelConfigRepository;
import com.summit.dp.provider.application.service.ProviderConfigService;
import com.summit.dp.user_configs.application.vo.SettingsView;
import com.summit.dp.user_configs.domain.model.UserConfig;
import com.summit.harness.springbootautoconfigure.properties.agent.AgentChatProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 请求级模型必须保留配置的超时，防止主会话和子会话落回 SDK 默认值。 */
class RuntimeModelTimeoutTest {
    private final ModelConfigRepository repository = mock(ModelConfigRepository.class);
    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(ChatPropertiesConfiguration.class)
            .withBean(ModelConfigRepository.class, () -> repository)
            .withBean(ProviderConfigService.class, () -> mock(ProviderConfigService.class))
            .withBean(ModelServiceImpl.class);

    @ParameterizedTest
    @CsvSource({"120s, 120000", "375ms, 375"})
    void configuredTimeoutReachesRequestsWithAndWithoutUserSettings(String timeout, long expectedMillis) {
        when(repository.findById(7L)).thenReturn(Optional.of(
                new ModelConfig(7L, "https://example.invalid/v1", "test-key", "test-model", null, true)));
        contextRunner.withPropertyValues("lingxi.agent.model.conf.chat.timeout=" + timeout).run(context -> {
            ModelServiceImpl service = context.getBean(ModelServiceImpl.class);
            SettingsView settings = SettingsView.builder()
                    .modelId(7L).maxTokens(1234).reasoningEffort("high").teamSize(10)
                    .streamChat(UserConfig.DEFAULT_STREAM_CHAT)
                    .build();

            RuntimeModel withSettings = service.resolveRuntimeConfig(7L, settings);
            assertEquals(Duration.ofMillis(expectedMillis), withSettings.config().getTimeout());
            assertEquals(Duration.ofMillis(expectedMillis), service.runtimeConfig(7L, null).getTimeout());
            assertEquals("https://example.invalid/v1", withSettings.config().getBaseUrl());
            assertEquals("test-key", withSettings.config().getApiKey());
            assertEquals("test-model", withSettings.config().getModelName());
            assertEquals(1234, withSettings.config().getMaxTokens());
            assertEquals("high", withSettings.config().getReasoningEffort());
            assertTrue(withSettings.vision());
            assertTrue(withSettings.config().isReturnThinking());
            assertTrue(withSettings.config().isSendThinking());
            assertTrue(withSettings.config().isReuseModelForCompaction());
            // 设置默认 streamChat=true（未配置时按 DEFAULT_STREAM_CHAT 归一），连接必须体现流式。
            assertTrue(withSettings.config().isStream());
            assertTrue(service.runtimeConfig(7L, null).isReuseModelForCompaction());
        });
    }

    @Test
    void missingTimeoutUsesTheFrameworkDefault() {
        when(repository.findById(7L)).thenReturn(Optional.of(
                new ModelConfig(7L, "https://example.invalid/v1", "test-key", "test-model", null, false)));
        contextRunner.run(context -> assertEquals(Duration.ofSeconds(60),
                context.getBean(ModelServiceImpl.class).runtimeConfig(7L, null).getTimeout()));
    }

    @Test
    void directCreateWithoutCompactModelHonoursStreamSetting() {
        // 覆盖「设置里没有压缩模型」的直建路径：返回非空且流式跟随设置，
        // 防止该类变异悄悄改成返回 null。
        SettingsView streamOff = SettingsView.builder().teamSize(10).streamChat(false).build();
        RuntimeModel off = RuntimeModel.create("https://example.invalid/v1", "k", "m", ModelProtocol.OPENAI,
                ModelCapability.CHAT, false, streamOff, Duration.ofSeconds(30), null, null);
        assertFalse(off.config().isStream());
        assertTrue(off.config().isReturnThinking());
        assertNull(off.config().getCompactModel());

        SettingsView streamOn = SettingsView.builder().teamSize(10).streamChat(true).build();
        assertTrue(RuntimeModel.create("https://example.invalid/v1", "k", "m", ModelProtocol.OPENAI,
                ModelCapability.CHAT, false, streamOn, Duration.ofSeconds(30), null, null).config().isStream());
    }

    @Test
    void promptCacheOptionsReachTheRequestLevelModelConfig() {
        // 框架只在请求级配置带 anthropicOptions 时打 cache_control；进程内构造也必须带上。
        RuntimeModel direct = RuntimeModel.create("https://example.invalid/v1", "k", "claude-sonnet-4-6",
                ModelProtocol.ANTHROPIC, ModelCapability.CHAT, false, null, Duration.ofSeconds(30), null,
                new PromptCacheOptions(true, "1h", true));
        assertNotNull(direct.config().getAnthropicOptions(), "请求级配置缺 anthropicOptions 时不会发 cache_control");
        assertTrue(direct.config().getAnthropicOptions().promptCache());
        assertEquals("1h", direct.config().getAnthropicOptions().promptCacheTtl());
        assertTrue(direct.config().getAnthropicOptions().promptCacheConversation());
        assertNull(direct.config().getAnthropicOptions().thinkingType(), "思考模式仍由框架按 reasoningEffort 推断");

        assertNull(RuntimeModel.create("https://example.invalid/v1", "k", "m", ModelProtocol.OPENAI,
                ModelCapability.CHAT, false, null, Duration.ofSeconds(30), null, null).config().getAnthropicOptions(),
                "未声明缓存时不得凭空写入选项");
    }

    @Test
    void chatYamlPromptCacheSwitchReachesRuntimeRequests() {
        when(repository.findById(7L)).thenReturn(Optional.of(
                new ModelConfig(7L, "https://example.invalid/v1", "test-key", "claude-sonnet-4-6", null, false)));
        contextRunner.withPropertyValues("lingxi.agent.model.conf.chat.prompt-cache=false",
                "lingxi.agent.model.conf.chat.prompt-cache-ttl=5m").run(context -> {
            assertNotNull(context.getBean(ModelServiceImpl.class).runtimeConfig(7L, null).getAnthropicOptions(),
                    "yaml 开关必须落到请求级配置，否则整组缓存配置等于没配");
            assertFalse(context.getBean(ModelServiceImpl.class).runtimeConfig(7L, null)
                    .getAnthropicOptions().promptCache());
            assertEquals("5m", context.getBean(ModelServiceImpl.class).runtimeConfig(7L, null)
                    .getAnthropicOptions().promptCacheTtl());
        });
    }

    @Test
    void streamFlagFollowsUserSetting() {
        when(repository.findById(7L)).thenReturn(Optional.of(
                new ModelConfig(7L, "https://example.invalid/v1", "test-key", "test-model", null, false)));
        contextRunner.run(context -> {
            ModelServiceImpl service = context.getBean(ModelServiceImpl.class);
            // streamChat=false → 连接必须关掉流式；returnThinking/sendThinking 仍恒为 true（与流式无关）。
            SettingsView streamOff = SettingsView.builder().modelId(7L).teamSize(10).streamChat(false).build();
            RuntimeModel off = service.resolveRuntimeConfig(7L, streamOff);
            assertFalse(off.config().isStream());
            assertTrue(off.config().isReturnThinking());
            assertTrue(off.config().isSendThinking());

            // streamChat=true → 流式打开。
            SettingsView streamOn = SettingsView.builder().modelId(7L).teamSize(10).streamChat(true).build();
            assertTrue(service.resolveRuntimeConfig(7L, streamOn).config().isStream());
        });
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(AgentChatProperties.class)
    static class ChatPropertiesConfiguration {
    }
}
