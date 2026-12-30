package com.summit.lx.model;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.conf.TextModelConfig;
import com.summit.core.conversation.api.ChatResponseEntity;
import com.summit.core.conversation.api.ToolCallRequest;
import com.summit.core.conversation.message.AiMessageEntity;
import com.summit.core.model.ModelGateway;
import com.summit.core.model.ModelProtocol;
import com.summit.core.model.ModelProvider;
import com.summit.core.model.chat.ChatModel;
import com.summit.lx.model.api.controller.PromptOptimizationController;
import com.summit.lx.model.application.service.ModelService;
import com.summit.lx.model.application.service.PromptOptimizationService;
import com.summit.lx.model.application.service.SingleTurnChat;
import com.summit.lx.model.application.vo.RuntimeModel;
import com.summit.lx.model.domain.model.ModelCapability;
import com.summit.lx.shared.config.GlobalExceptionHandler;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.user_configs.application.service.SettingsProvider;
import com.summit.lx.user_configs.application.vo.BypassSettings;
import com.summit.lx.user_configs.application.vo.SettingsView;
import com.summit.harness.net.openai.*;
import com.sun.net.httpserver.HttpServer;
import com.summit.runtime.model.DefaultModelGateway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class PromptOptimizationTest {
    private final ModelService models = mock(ModelService.class);
    private final SettingsProvider settings = mock(SettingsProvider.class);
    private final SingleTurnChat chat = mock(SingleTurnChat.class);
    private final PromptOptimizationService service = new PromptOptimizationService(models, settings, chat);
    /** 对话模型 9007199254740993、旁路模型 7：优化必须走旁路模型。 */
    private final SettingsView current = SettingsView.builder()
            .modelId(7L)
            .maxTokens(258000)
            .reasoningEffort("medium")
            .teamSize(10)
            .bypass(new BypassSettings(7L, null, false, false, false, false))
            .build();

    @BeforeEach
    void configureModel() throws Exception {
        when(settings.current()).thenReturn(Optional.of(current));
        when(models.bypassRuntimeModel(any(), eq(current))).thenReturn(new RuntimeModel(TextModelConfig.builder()
                .baseUrl("https://example.invalid/v1").apiKey("test-key").modelName("text-model").build(), false));
        when(chat.call(any(), anyMap(), any(), any())).thenReturn(response("优化后的提示词"));
    }

    @Test
    void usesBypassModelAndPassesOriginalPromptWithNoThinkingBudget() throws Exception {
        String original = "  先修复问题，再设计方案；Agent=123，team=456，禁止修改 D:/private。\n保留这些约束  ";
        assertEquals("优化后的提示词", service.optimize(original));
        verify(models).bypassRuntimeModel(7L, current);
        ArgumentCaptor<TextModelConfig> config = ArgumentCaptor.forClass(TextModelConfig.class);
        ArgumentCaptor<String> systemPrompt = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> content = ArgumentCaptor.forClass(String.class);
        verify(chat).call(config.capture(), anyMap(), systemPrompt.capture(), content.capture());
        assertEquals(Duration.ofSeconds(60), config.getValue().getTimeout());
        assertEquals(8192, config.getValue().getMaxTokens());
        assertFalse(config.getValue().isReturnThinking());
        assertFalse(config.getValue().isSendThinking());
        assertEquals(original, content.getValue());
        // 系统提示必须约束成"只输出正文"，否则模型会回答原文里的任务。
        assertTrue(systemPrompt.getValue().contains("Output only the optimized prompt text"));
    }

    @Test
    void rejectsWhenBypassModelIsMissing() {
        when(settings.current()).thenReturn(Optional.of(SettingsView.builder().modelId(7L).build()));
        ClientException error = assertThrows(ClientException.class, () -> service.optimize("请优化原文"));
        assertTrue(error.getMessage().contains("旁路模型"));
        verifyNoInteractions(chat);
    }

    @Test
    void invalidInputDoesNotInvokeAModel() {
        assertThrows(ClientException.class, () -> service.optimize(null));
        assertThrows(ClientException.class, () -> service.optimize(" \n "));
        assertThrows(ClientException.class, () -> service.optimize("x".repeat(20001)));
        verifyNoInteractions(models, chat);
    }

    @Test
    void missingModelIsRejectedWithoutTouchingTheGateway() {
        when(settings.current()).thenReturn(Optional.empty());
        assertThrows(ClientException.class, () -> service.optimize("原文"));
        verifyNoInteractions(chat);
    }

    @ParameterizedTest
    @MethodSource("unusableResponses")
    void emptyToolCallingAndTruncatedResponsesAreRejected(ChatResponseEntity result) throws Exception {
        when(chat.call(any(), anyMap(), any(), any())).thenReturn(result);
        assertThrows(ClientException.class, () -> service.optimize("原文"));
        verify(chat, times(1)).call(any(), anyMap(), any(), any());
    }

    static Stream<ChatResponseEntity> unusableResponses() {
        ChatResponseEntity tools = response("不要采用这段文本");
        tools.getAiMessageEntity().setToolCalls(List.of(new ToolCallRequest("call-1", "unexpected", 0, "{}")));
        ChatResponseEntity truncated = response("只有一半的优化结果");
        truncated.setMeta(ChatResponseEntity.Meta.builder().finishReason(ChatResponseEntity.FinishReason.LENGTH).build());
        return Stream.of(null, ChatResponseEntity.builder().build(), response(" \n "), tools, truncated);
    }

    @Test
    void endpointReturnsTextAndIgnoresClientModelId() throws Exception {
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new PromptOptimizationController(service))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        // 请求里夹带 modelId 不再采信：模型只有设置里的旁路模型一个来源。
        mvc.perform(post("/model/optimize-prompt").contentType(APPLICATION_JSON)
                        .content("{\"prompt\":\"优化原文\",\"modelId\":\"9007199254740993\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(1))
                .andExpect(jsonPath("$.data").value("优化后的提示词"));
        verify(models).bypassRuntimeModel(7L, current);
        verify(models, never()).runtimeConfig(eq(9007199254740993L), any());
        when(chat.call(any(), anyMap(), any(), any())).thenThrow(new IllegalStateException("provider-secret"));
        mvc.perform(post("/model/optimize-prompt").contentType(APPLICATION_JSON).content("{\"prompt\":\"原文\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.errMsg").value("提示词优化失败，请检查模型连接后重试"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void rendersDynamicSessionHeaderFromSessionIdOrFallsBackToGeneratedId() {
        when(models.bypassRuntimeModel(7L, current)).thenReturn(new RuntimeModel(
                TextModelConfig.builder().baseUrl("https://example.invalid/v1").apiKey("test-key").modelName("text-model").build(),
                false, ModelCapability.CHAT,
                new RuntimeModel.HeaderTemplates(Map.of("x-opencode-session", "{{sessionId}}"), Map.of())));

        service.optimize("优化这段草稿", "88");
        service.optimize("新草稿页无会话标识");

        ArgumentCaptor<Map<String, String>> headers = ArgumentCaptor.forClass(Map.class);
        verify(chat, times(2)).call(any(), headers.capture(), any(), any());
        assertEquals(Map.of("x-opencode-session", "88"), headers.getAllValues().get(0),
                "带了当前会话标识时，动态头必须使用该会话标识");
        String fallback = headers.getAllValues().get(1).get("x-opencode-session");
        assertNotNull(fallback, "未带会话标识时必须回落临时标识，不得省略会话头");
        assertFalse(fallback.isBlank());
    }

    @Test
    void realProviderWireRequestContainsNoToolsOrToolChoice() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        AtomicReference<JsonNode> captured = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            captured.set(mapper.readTree(exchange.getRequestBody()));
            byte[] bytes = "{\"id\":\"test\",\"object\":\"chat.completion\",\"model\":\"text-model\",\"choices\":[{\"index\":0,\"message\":{\"role\":\"assistant\",\"content\":\"优化后的提示词\"},\"finish_reason\":\"stop\"}],\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":5,\"total_tokens\":15}}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        try {
            TextModelConfig config = TextModelConfig.builder().baseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1/chat/completions")
                    .apiKey("test-key").modelName("text-model").protocol(ModelProtocol.OPENAI).build();
            when(models.bypassRuntimeModel(7L, current)).thenReturn(new RuntimeModel(config, false));
            ModelGateway gateway = DefaultModelGateway.withBuiltInBindings(List.of(openAiChatProvider()));
            PromptOptimizationService wired = new PromptOptimizationService(models, settings, new SingleTurnChat(gateway));
            assertEquals("优化后的提示词", wired.optimize("原始输入"));
            JsonNode body = captured.get();
            assertNotNull(body);
            assertEquals(2, body.path("messages").size());
            assertEquals("user", body.path("messages").get(1).path("role").asText());
            assertEquals("原始输入", body.path("messages").get(1).path("content").asText());
            JsonNode canary = mapper.readTree("{\"tools\":[{}],\"tool_choice\":\"auto\"}");
            assertTrue(canary.has("tools") && canary.has("tool_choice"));
            assertFalse(body.has("tools"));
            assertFalse(body.has("tool_choice"));
        } finally {
            server.stop(0);
        }
    }

    private static ChatResponseEntity response(String text) {
        return ChatResponseEntity.builder().aiMessageEntity(AiMessageEntity.builder().text(text).build()).build();
    }

    /**
     * 框架自带的 OpenAI 协议 chat provider，装配方式与生产一致。
     *
     * <p>这里直接构造 harness-net 的 {@link DefaultChatModel}（生产环境同一份实现），
     * 再走生产同一套 {@code withBuiltInBindings} 网关，保证断言打到真实线上请求体。</p>
     */
    private static ModelProvider<TextModelConfig, ChatModel> openAiChatProvider() {
        return new ModelProvider<>() {
            @Override
            public ModelProtocol protocol() {
                return ModelProtocol.OPENAI;
            }

            @Override
            public Class<TextModelConfig> configType() {
                return TextModelConfig.class;
            }

            @Override
            public Class<ChatModel> modelType() {
                return ChatModel.class;
            }

            @Override
            public ChatModel create(TextModelConfig config) {
                ObjectMapper mapper = new ObjectMapper();
                return new DefaultChatModel(config,
                        new ModelChatResolver(new RequestBodyFactory(new MessageSerializer(mapper), mapper), mapper, new ResponseSerializer()),
                        HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build());
            }
        };
    }
}
