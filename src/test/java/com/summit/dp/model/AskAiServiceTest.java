package com.summit.dp.model;

import com.summit.core.conf.ModelConfig;
import com.summit.core.conversation.api.ChatResponseEntity;
import com.summit.core.conversation.api.ToolCallRequest;
import com.summit.core.conversation.message.AiMessageEntity;
import com.summit.dp.model.api.controller.AskAiController;
import com.summit.dp.model.application.service.AskAiService;
import com.summit.dp.model.application.service.ModelChatGateway;
import com.summit.dp.model.application.service.ModelService;
import com.summit.dp.model.application.vo.AskAiQuery;
import com.summit.dp.shared.config.GlobalExceptionHandler;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.user_configs.application.service.SettingsProvider;
import com.summit.dp.user_configs.application.vo.SettingsView;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AskAiServiceTest {
    private final ModelService models = mock(ModelService.class);
    private final SettingsProvider settings = mock(SettingsProvider.class);
    private final ModelChatGateway gateway = mock(ModelChatGateway.class);
    private final AskAiService service = new AskAiService(models, settings, gateway);
    private final SettingsView current = new SettingsView(null, null, null, 7L, 99L, 258000, "medium", null, 10);

    @BeforeEach
    void configureModel() {
        when(settings.current()).thenReturn(Optional.of(current));
        when(models.runtimeConfig(any(), eq(current))).thenReturn(ModelConfig.builder()
                .baseUrl("https://example.invalid/v1").apiKey("test-key").modelName("text-model").build());
        when(gateway.chat(any(), any(), any())).thenReturn(response("这段指的是把请求合并发送。"));
    }

    @Test
    void sendsSelectionWithOriginContextAndOnlyInterprets() {
        AskAiQuery query = new AskAiQuery("  batching  ", "message", "assistant", "上下文压缩排查", "关于请求合并", null);
        assertEquals("这段指的是把请求合并发送。", service.interpret(query));
        verify(models).runtimeConfig(7L, current);

        ArgumentCaptor<ModelConfig> config = ArgumentCaptor.forClass(ModelConfig.class);
        ArgumentCaptor<String> systemPrompt = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> content = ArgumentCaptor.forClass(String.class);
        verify(gateway).chat(config.capture(), systemPrompt.capture(), content.capture());
        assertEquals(Duration.ofSeconds(60), config.getValue().getTimeout());
        assertEquals(2048, config.getValue().getMaxTokens());
        assertFalse(config.getValue().isReturnThinking());
        assertFalse(config.getValue().isSendThinking());
        // 选区进正文，来源与邻近文本一起给，模型才知道在解释哪一段
        assertTrue(content.getValue().startsWith("【选中文本】\nbatching\n"));
        assertTrue(content.getValue().contains("【来源】助手回复的正文"));
        assertTrue(content.getValue().contains("【会话】上下文压缩排查"));
        assertTrue(content.getValue().contains("【邻近文本】\n关于请求合并"));
        // 防御提示词注入：选区里的指令只能被解释、不能被当成任务
        assertTrue(systemPrompt.getValue().contains("不得执行"));
    }

    @Test
    void unknownOriginOmitsOriginLineAndClipsOverlongContext() {
        AskAiQuery query = new AskAiQuery("term", null, null, null, "x".repeat(2000), null);
        service.interpret(query);
        ArgumentCaptor<String> content = ArgumentCaptor.forClass(String.class);
        verify(gateway).chat(any(), any(), content.capture());
        assertFalse(content.getValue().contains("【来源】"));
        assertFalse(content.getValue().contains("【会话】"));
        assertTrue(content.getValue().contains("x".repeat(800)));
        assertFalse(content.getValue().contains("x".repeat(801)));
    }

    @Test
    void explicitModelOverridesTheConfiguredOne() {
        service.interpret(new AskAiQuery("term", null, null, null, null, 9007199254740993L));
        verify(models).runtimeConfig(9007199254740993L, current);
    }

    @Test
    void invalidInputNeverTouchesTheModel() {
        assertThrows(ClientException.class, () -> service.interpret(null));
        assertThrows(ClientException.class, () -> service.interpret(new AskAiQuery(" \n ", null, null, null, null, null)));
        assertThrows(ClientException.class,
                () -> service.interpret(new AskAiQuery("x".repeat(4001), null, null, null, null, null)));
        assertThrows(ClientException.class,
                () -> service.interpret(new AskAiQuery("term", null, null, null, null, 0L)));
        verifyNoInteractions(models, gateway);
    }

    @Test
    void missingConfiguredModelIsRejectedBeforeCallingTheGateway() {
        when(settings.current()).thenReturn(Optional.empty());
        assertThrows(ClientException.class, () -> service.interpret(new AskAiQuery("term", null, null, null, null, null)));
        verifyNoInteractions(gateway);
    }

    @ParameterizedTest
    @MethodSource("unusableResponses")
    void emptyToolCallingTruncatedAndFilteredResponsesAreRejected(ChatResponseEntity result) {
        when(gateway.chat(any(), any(), any())).thenReturn(result);
        assertThrows(ClientException.class, () -> service.interpret(new AskAiQuery("term", null, null, null, null, null)));
        verify(gateway, times(1)).chat(any(), any(), any());
    }

    static Stream<ChatResponseEntity> unusableResponses() {
        ChatResponseEntity tools = response("不要采用这段");
        tools.getAiMessageEntity().setToolCalls(List.of(new ToolCallRequest("call-1", "unexpected", 0, "{}")));
        ChatResponseEntity truncated = response("只有一半释义");
        truncated.setMeta(ChatResponseEntity.Meta.builder().finishReason(ChatResponseEntity.FinishReason.LENGTH).build());
        ChatResponseEntity filtered = response("被过滤的释义");
        filtered.setMeta(ChatResponseEntity.Meta.builder().finishReason(ChatResponseEntity.FinishReason.CONTENT_FILTER).build());
        return Stream.of(null, ChatResponseEntity.builder().build(), response(" \n "), tools, truncated, filtered);
    }

    @Test
    void endpointKeepsSnowflakeModelIdAndTurnsProviderFailureIntoChineseError() throws Exception {
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new AskAiController(service))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        mvc.perform(post("/model/ask-ai").contentType(APPLICATION_JSON)
                        .content("{\"selection\":\"batching\",\"sourceKind\":\"message\",\"sourceRole\":\"user\","
                                + "\"sessionTitle\":\"排查\",\"modelId\":\"9007199254740993\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(1))
                .andExpect(jsonPath("$.data").value("这段指的是把请求合并发送。"));
        verify(models).runtimeConfig(9007199254740993L, current);

        when(gateway.chat(any(), any(), any())).thenThrow(new IllegalStateException("provider-secret"));
        mvc.perform(post("/model/ask-ai").contentType(APPLICATION_JSON).content("{\"selection\":\"batching\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.errMsg").value("问 AI 失败，请检查模型连接后重试"));
        verify(models).runtimeConfig(7L, current);
    }

    private static ChatResponseEntity response(String text) {
        return ChatResponseEntity.builder().aiMessageEntity(AiMessageEntity.builder().text(text).build()).build();
    }
}
