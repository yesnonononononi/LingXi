package com.summit.dp.model;

import com.summit.core.agent.AgentRequest;
import com.summit.core.agent.ContextSpec;
import com.summit.core.agent.Execution;
import com.summit.core.compact.ContextAttachmentProvider;
import com.summit.core.compact.ContextCompactRequest;
import com.summit.core.compact.Tokenizer;
import com.summit.core.conf.CompactModelConfig;
import com.summit.core.conf.ModelBehavior;
import com.summit.core.conf.ModelConfig;
import com.summit.core.conf.SensitiveDataProvider;
import com.summit.core.conf.SensitiveDataSpec;
import com.summit.core.conf.TextModelConfig;
import com.summit.core.conversation.ConversationManager;
import com.summit.core.conversation.api.ChatResponseEntity;
import com.summit.core.conversation.event.ContextEventPublisher;
import com.summit.core.conversation.message.AiMessageEntity;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.core.model.ModelGateway;
import com.summit.core.model.ModelProtocol;
import com.summit.core.model.ModelProvider;
import com.summit.core.model.chat.ChatModel;
import com.summit.core.runtime.loop.ContextUsageReporter;
import com.summit.core.runtime.loop.ExecutionRepository;
import com.summit.core.tool.ToolExecution;
import com.summit.dp.model.Infrastructure.config.CompactionProperties;
import com.summit.dp.model.api.controller.SettingsController;
import com.summit.dp.model.application.service.ModelService;
import com.summit.harness.springbootautoconfigure.config.ConversationConfig;
import com.summit.runtime.compact.DefaultContextPruner;
import com.summit.runtime.compact.DefaultModelCompacter;
import com.summit.runtime.compact.RequestCompactModelResolver;
import com.summit.runtime.conversation.DefaultConversationManager;
import com.summit.runtime.conversation.DefaultTokenizer;
import com.summit.runtime.loop.control.InMemoryActiveExecutionRegistry;
import com.summit.runtime.model.DefaultModelGateway;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/** 压缩的调用语义与设置页展示必须同源：数字由框架常量给出，业务 yaml 不再另设一份压缩档。 */
class CompactionOutputLimitTest {
    private final List<TextModelConfig> selected = new ArrayList<>();
    private final List<Integer> versions = new ArrayList<>();
    private final TextModelConfig original = TextModelConfig.builder().baseUrl("https://chat.invalid/v1")
            .apiKey("chat-key").modelName("chat").protocol(ModelProtocol.OPENAI)
            .timeout(Duration.ofSeconds(120)).maxTokens(102400).reuseModelForCompaction(true)
            // 对话侧的思考语义：摘要绝不能继承这两个值，否则会用思考烧掉自己的输出预算
            .reasoningEffort("max").returnThinking(true).build();
    private final TextModelConfig dedicated = original.toBuilder().reuseModelForCompaction(false)
            .compactModel(new CompactModelConfig("https://compact.invalid/v1", "compact-key", "summary"))
            .build();

    private ApplicationContextRunner contextRunner() {
        ModelProvider<TextModelConfig, ChatModel> provider = new ModelProvider<>() {
            public ModelProtocol protocol() { return ModelProtocol.OPENAI; }
            public Class<TextModelConfig> configType() { return TextModelConfig.class; }
            public Class<ChatModel> modelType() { return ChatModel.class; }
            public ChatModel create(TextModelConfig config) {
                selected.add(config);
                return request -> ChatResponseEntity.builder().aiMessageEntity(AiMessageEntity.builder()
                        .text("{\"summary\":\"有效摘要\"}").build()).build();
            }
        };
        ModelGateway gateway = DefaultModelGateway.withBuiltInBindings(List.of(provider));
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(ConversationConfig.class))
                .withUserConfiguration(CompactionProperties.class, RevisionConfiguration.class)
                .withBean(ModelGateway.class, () -> gateway)
                .withBean("contextPruner", DefaultContextPruner.class, () -> mock(DefaultContextPruner.class))
                .withBean(ConversationManager.class, () -> DefaultConversationManager.builder().contextAttachmentProvider(ContextAttachmentProvider.NONE).build())
                .withBean(Tokenizer.class, DefaultTokenizer::new)
                .withBean(ContextUsageReporter.class, () -> new ContextUsageReporter(new DefaultTokenizer(),
                        102400, new ContextEventPublisher(List.of()), 1))
                .withBean(ExecutionRepository.class, InMemoryActiveExecutionRegistry::new)
                .withBean(RevisionSource.class, () -> new RevisionSource((id, version) -> {
                    assertEquals(7L, id.longValue());
                    versions.add(version);
                    return version == 1 ? original : version == 2 ? dedicated : null;
                }));
    }

    @Test
    void automaticAndToolCompactionUseTheDisplayedLimitWithoutChangingChatRevisions() {
        contextRunner().run(context -> {
            assertNull(context.getStartupFailure());
            assertEquals(1, context.getBeansOfType(RequestCompactModelResolver.class).size());
            DefaultModelCompacter compacter = context.getBean(DefaultModelCompacter.class);
            Execution execution = Execution.create(request(2), "test");
            execution.setMessages(new ArrayList<>(List.of(UserMessageEntity.from("历史内容"))));
            context.getBean(ExecutionRepository.class).save(execution);

            assertTrue(compacter.compact(new ContextCompactRequest(execution)));
            assertTrue(compacter.execute(ToolExecution.builder().executionId(execution.getId())
                    .args("历史内容").build()).isSuccess());

            int displayedLimit = new SettingsController(mock(ModelService.class),
                    context.getBean(CompactionProperties.class)).compaction().getData().compactMaxTokens();
            assertTrue(displayedLimit > 0);
            assertEquals(2, selected.size());
            for (TextModelConfig compact : selected) {
                // 压缩档不继承对话思考强度，也不能向兼容接口强塞 none。
                assertNull(compact.getReasoningEffort());
                assertFalse(compact.isReturnThinking());
                assertFalse(compact.isSendThinking());
                assertEquals(displayedLimit, compact.getMaxTokens());
                assertEquals("https://compact.invalid/v1", compact.getBaseUrl());
                assertEquals("compact-key", compact.getApiKey());
                assertEquals("summary", compact.getModelName());
            }
            // 对话侧的配置快照不被压缩改写。
            assertEquals(102400, dedicated.getMaxTokens());
            assertEquals(102400, original.getMaxTokens());
            assertEquals("max", original.getReasoningEffort());
            assertEquals(List.of(2, 2), versions);
        });
    }

    @Test
    void reusedChatConnectionKeepsItsEndpointAndTakesTheCompactionBehavior() {
        contextRunner().run(context -> {
            // 解析只给出配置，不替调用方建模型：网关建连那一步在这里没有发生。
            TextModelConfig compact = context.getBean(RequestCompactModelResolver.class).resolve(request(1)).config();
            assertTrue(selected.isEmpty(), "解压阶段不得自行建连");
            assertEquals(ModelBehavior.COMPACT.maxTokens(), compact.getMaxTokens());
            assertEquals("chat-key", compact.getApiKey());
            // 压缩沿用对话请求的线路协议：选实现只靠协议，不再有独立的压缩档 provider 名。
            assertEquals(ModelProtocol.OPENAI, compact.getProtocol());
            // 复用连接时仍省略 effort，并显式关闭思考回传。
            assertNull(compact.getReasoningEffort());
            assertFalse(compact.isReturnThinking());
            assertFalse(compact.isSendThinking());
            assertEquals(102400, original.getMaxTokens());
            assertTrue(original.isReuseModelForCompaction());
            assertEquals(List.of(1), versions);
        });
    }

    @Test
    void requestWithoutModelConfigurationReferenceFailsInsteadOfBorrowingAnApplicationDefault() {
        contextRunner().run(context -> {
            assertThrows(IllegalStateException.class,
                    () -> context.getBean(RequestCompactModelResolver.class).resolve(AgentRequest.builder().build()));
            assertTrue(selected.isEmpty(), "没有请求级配置时不得凭空建连");
        });
    }

    @Test
    void applicationYamlDeclaresNoApplicationLevelModelConfiguration() {
        YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new ClassPathResource("application.yaml"));
        Properties properties = yaml.getObject();
        assertNotNull(properties);
        // 框架已删除应用级模型配置契约，残留键不会再被任何一方读取：这类「配置看着在、其实没生效」
        // 的漂移没有运行期报错，只能靠本类拦截。
        String[] leftovers = properties.stringPropertyNames().stream()
                .filter(name -> name.startsWith("lingxi.agent.model.conf."))
                .toArray(String[]::new);
        assertTrue(leftovers.length == 0, "application.yaml 仍声明了应用级模型配置：" + String.join(", ", leftovers));
    }

    @Test
    void unavailableRevisionStillFailsInsteadOfBorrowingAnotherConnection() {
        contextRunner().run(context -> {
            assertThrows(IllegalStateException.class,
                    () -> context.getBean(RequestCompactModelResolver.class).resolve(request(99)));
            assertTrue(selected.isEmpty());
            assertEquals(List.of(99), versions);
        });
    }

    private AgentRequest request(int version) {
        return AgentRequest.builder().contextSpec(ContextSpec.builder().context(List.of(UserMessageEntity.from("历史内容"))).build())
                .modelConfigSpec(new SensitiveDataSpec(7L, version)).build();
    }

    /** 保留泛型信息，确保测试与实际配置提供器按同一类型注入。 */
    @Configuration(proxyBeanMethods = false)
    static class RevisionConfiguration {
        @Bean
        SensitiveDataProvider<ModelConfig> modelRevisions(RevisionSource source) {
            return source.provider();
        }
    }

    private record RevisionSource(SensitiveDataProvider<ModelConfig> provider) {
    }
}
