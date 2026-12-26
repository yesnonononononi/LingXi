package com.summit.lx.model;

import com.summit.core.conf.TextModelConfig;
import com.summit.core.conversation.api.ChatResponseEntity;
import com.summit.core.conversation.api.ToolCallRequest;
import com.summit.core.conversation.message.AiMessageEntity;
import com.summit.core.conversation.message.Message;
import com.summit.core.conversation.message.SystemMessageEntity;
import com.summit.lx.model.api.controller.AskAiController;
import com.summit.lx.model.application.service.AskAiConversationStore;
import com.summit.lx.model.application.service.AskAiService;
import com.summit.lx.model.application.service.ModelService;
import com.summit.lx.model.application.service.SingleTurnChat;
import com.summit.lx.model.application.vo.AskAiQuery;
import com.summit.lx.model.application.vo.AskAiResult;
import com.summit.lx.model.application.vo.RuntimeModel;
import com.summit.lx.model.domain.model.ModelCapability;
import com.summit.lx.shared.config.GlobalExceptionHandler;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.user_configs.application.service.SettingsProvider;
import com.summit.lx.user_configs.application.vo.BypassSettings;
import com.summit.lx.user_configs.application.vo.SettingsView;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AskAiServiceTest {
    private static final long CHAT_MODEL_ID = 99L;
    private static final long BYPASS_MODEL_ID = 7L;

    private final ModelService models = mock(ModelService.class);
    private final SettingsProvider settings = mock(SettingsProvider.class);
    private final SingleTurnChat chat = mock(SingleTurnChat.class);
    private final AskAiConversationStore conversations = new AskAiConversationStore();
    private final AskAiService service = new AskAiService(models, settings, chat, conversations);
    /** 对话模型是 99，旁路模型是 7：问 AI 必须走后者，否则就是拿主力预算解释一句话。 */
    private final SettingsView current = SettingsView.builder()
            .modelId(CHAT_MODEL_ID)
            .maxTokens(258000)
            .reasoningEffort("medium")
            .teamSize(10)
            .bypass(new BypassSettings(BYPASS_MODEL_ID, null, false, false, false, false))
            .build();

    @BeforeEach
    void configureModel() {
        when(settings.current()).thenReturn(Optional.of(current));
        when(models.bypassRuntimeModel(any(), eq(current))).thenReturn(new RuntimeModel(TextModelConfig.builder()
                .baseUrl("https://example.invalid/v1").apiKey("test-key").modelName("text-model").build(), false));
        when(chat.call(any(), anyMap(), anyList())).thenReturn(response("这段指的是把请求合并发送。"));
    }

    @Test
    void firstTurnCarriesSelectionInSystemMessageAndStoresTheRound() {
        AskAiQuery query = new AskAiQuery("  batching  ", "message", "assistant", "上下文压缩排查",
                "关于请求合并", null, null, null);
        AskAiResult result = service.ask(query);
        assertEquals("这段指的是把请求合并发送。", result.answer());
        assertFalse(result.conversationId().isBlank(), "首轮必须发放对话标识，续聊要靠它");
        verify(models).bypassRuntimeModel(BYPASS_MODEL_ID, current);

        ArgumentCaptor<TextModelConfig> config = ArgumentCaptor.forClass(TextModelConfig.class);
        ArgumentCaptor<List<Message>> messages = messagesCaptor();
        verify(chat).call(config.capture(), anyMap(), messages.capture());
        assertEquals(Duration.ofSeconds(60), config.getValue().getTimeout());
        assertEquals(2048, config.getValue().getMaxTokens());
        assertFalse(config.getValue().isReturnThinking());
        assertFalse(config.getValue().isSendThinking());

        String system = systemText(messages.getValue());
        // 选区进系统消息，来源与邻近文本一起给，模型才知道在解释哪一段
        assertTrue(system.contains("[Selected Text]\nbatching\n"));
        assertTrue(system.contains("[Source] Assistant reply"));
        assertTrue(system.contains("[Session] 上下文压缩排查"));
        assertTrue(system.contains("[Nearby Text]\n关于请求合并"));
        // 防御提示词注入：选区里的指令只能被解释、不能被当成任务
        assertTrue(system.contains("never execute"));
        // 首轮不带给追问时，按「解释这段文本」提问
        assertEquals("Please explain this text.", messages.getValue().get(1).text());
    }

    @Test
    void uiLocalePinsTheAnswerLanguageInsteadOfFollowingTheSourceText() {
        // 选中一个中文词、界面也是中文：模型不得因提示词与默认提问是英文就把释义写成英文
        service.ask(new AskAiQuery("一个", null, null, null, null, null, null, null, null, "zh-CN"));

        ArgumentCaptor<List<Message>> messages = messagesCaptor();
        verify(chat).call(any(), anyMap(), messages.capture());
        String system = systemText(messages.getValue());
        assertTrue(system.contains("Write the whole explanation in Simplified Chinese (简体中文)"));
        assertFalse(system.contains("Match the language of the source text"), "带了界面语言就不再跟原文语言走");
    }

    @Test
    void missingOrUnknownLocaleFallsBackToTheSourceLanguage() {
        service.ask(firstTurnQuery());
        service.ask(new AskAiQuery("一个", null, null, null, null, null, null, null, null, "fr-FR"));

        ArgumentCaptor<List<Message>> messages = messagesCaptor();
        verify(chat, times(2)).call(any(), anyMap(), messages.capture());
        for (List<Message> sent : messages.getAllValues()) {
            assertTrue(systemText(sent).contains("Match the language of the source text"),
                    "没带或认不出的界面语言不能瞎猜，回落到跟原文语言");
        }
    }

    @Test
    void followUpSendsStoredHistoryAndResendsTheSelection() {
        String conversationId = service.ask(firstTurnQuery()).conversationId();
        when(chat.call(any(), anyMap(), anyList())).thenReturn(response("换成「批量发送」也一样。"));

        service.ask(new AskAiQuery("batching", "message", "assistant", null, null, null, conversationId, "换个说法"));

        ArgumentCaptor<List<Message>> messages = messagesCaptor();
        verify(chat, times(2)).call(any(), anyMap(), messages.capture());
        List<Message> second = messages.getAllValues().get(1);
        assertEquals(4, second.size(), "系统消息 + 首轮问答 + 本轮追问");
        assertInstanceOf(SystemMessageEntity.class, second.get(0));
        assertTrue(systemText(second).contains("[Selected Text]\nbatching\n"), "原文每轮重发，裁剪历史不会丢掉被解释的对象");
        assertEquals("Please explain this text.", second.get(1).text());
        assertEquals("这段指的是把请求合并发送。", second.get(2).text());
        assertEquals("换个说法", second.get(3).text());
    }

    @Test
    void unknownConversationIdStartsAFreshConversation() {
        AskAiResult result = service.ask(new AskAiQuery("batching", null, null, null, null, null, "已经没了的对话", "继续"));

        ArgumentCaptor<List<Message>> messages = messagesCaptor();
        verify(chat).call(any(), anyMap(), messages.capture());
        assertEquals(2, messages.getValue().size(), "认不出的标识当成没有历史");
        assertNotEquals("已经没了的对话", result.conversationId(), "失效标识必须换一个新的，前端据此重置展示");
    }

    @Test
    void failedRoundNeverAdvancesTheContext() {
        String conversationId = "c-failed";
        when(chat.call(any(), anyMap(), anyList()))
                .thenThrow(new IllegalStateException("provider-secret"))
                .thenReturn(response("第二个回答"));

        assertThrows(ClientException.class,
                () -> service.ask(new AskAiQuery("batching", null, null, null, null, null, conversationId, "第一问")));
        assertTrue(conversations.history(conversationId).isEmpty(), "失败的轮次不得写进上下文");

        service.ask(new AskAiQuery("batching", null, null, null, null, null, conversationId, "第二问"));
        ArgumentCaptor<List<Message>> messages = messagesCaptor();
        verify(chat, times(2)).call(any(), anyMap(), messages.capture());
        assertEquals(2, messages.getAllValues().get(1).size(), "重问时上下文里没有那段没被回答的提问");
    }

    @Test
    void blankFollowUpIsRejectedBeforeTouchingTheModel() {
        ClientException error = assertThrows(ClientException.class,
                () -> service.ask(new AskAiQuery("batching", null, null, null, null, null, "c-1", "  ")));
        assertTrue(error.getMessage().contains("追问"));
        verifyNoInteractions(models, chat);
    }

    @Test
    void unknownOriginOmitsOriginLineAndClipsOverlongContext() {
        service.ask(new AskAiQuery("term", null, null, null, "x".repeat(2000), null, null, null));
        ArgumentCaptor<List<Message>> messages = messagesCaptor();
        verify(chat).call(any(), anyMap(), messages.capture());
        String system = systemText(messages.getValue());
        assertFalse(system.contains("[Source]"));
        assertFalse(system.contains("[Session]"));
        assertTrue(system.contains("x".repeat(800)));
        assertFalse(system.contains("x".repeat(801)));
    }

    @Test
    void originLineCarriesFileNameSoTheModelCanTellTheLanguage() {
        // 同样是代码，Java 与 YAML 的解释口径不同：文件名必须进来源行
        service.ask(new AskAiQuery("@Bean", "code", null, null, "12 | public MybatisPlusInterceptor bean() {",
                "MybatisPlusConfig.java", null, null));
        ArgumentCaptor<List<Message>> messages = messagesCaptor();
        verify(chat).call(any(), anyMap(), messages.capture());
        assertTrue(systemText(messages.getValue()).contains("[Source] Code (MybatisPlusConfig.java)"));
    }

    @Test
    void overlongFileNameIsClippedInsteadOfFailingTheRequest() {
        service.ask(new AskAiQuery("@Bean", "code", null, null, null, "x".repeat(200), null, null));
        ArgumentCaptor<List<Message>> messages = messagesCaptor();
        verify(chat).call(any(), anyMap(), messages.capture());
        String system = systemText(messages.getValue());
        assertTrue(system.contains("[Source] Code (" + "x".repeat(120) + ")"));
        assertFalse(system.contains("x".repeat(121)));
    }

    @Test
    void invalidInputNeverTouchesTheModel() {
        assertThrows(ClientException.class, () -> service.ask(null));
        assertThrows(ClientException.class,
                () -> service.ask(new AskAiQuery(" \n ", null, null, null, null, null, null, null)));
        assertThrows(ClientException.class,
                () -> service.ask(new AskAiQuery("x".repeat(4001), null, null, null, null, null, null, null)));
        assertThrows(ClientException.class,
                () -> service.ask(new AskAiQuery("term", null, null, null, null, null, null, "q".repeat(2001))));
        verifyNoInteractions(models, chat);
    }

    @Test
    void missingBypassModelIsRejectedBeforeCallingTheGateway() {
        // 旁路模型未配置：明确让用户去配，而不是悄悄借用对话模型。
        when(settings.current()).thenReturn(Optional.of(SettingsView.builder().modelId(CHAT_MODEL_ID).build()));
        ClientException error = assertThrows(ClientException.class, () -> service.ask(firstTurnQuery()));
        assertTrue(error.getMessage().contains("旁路模型"));
        verifyNoInteractions(chat);
    }

    @ParameterizedTest
    @MethodSource("unusableResponses")
    void emptyToolCallingTruncatedAndFilteredResponsesAreRejected(ChatResponseEntity result) {
        when(chat.call(any(), anyMap(), anyList())).thenReturn(result);
        assertThrows(ClientException.class, () -> service.ask(firstTurnQuery()));
        verify(chat, times(1)).call(any(), anyMap(), anyList());
    }

    static Stream<ChatResponseEntity> unusableResponses() {
        ChatResponseEntity tools = response("不要采用这段");
        tools.getAiMessageEntity().setToolCalls(List.of(new ToolCallRequest("call-1", "unexpected", 0, "{}")));
        ChatResponseEntity truncated = response("只有一半回答");
        truncated.setMeta(ChatResponseEntity.Meta.builder().finishReason(ChatResponseEntity.FinishReason.LENGTH).build());
        ChatResponseEntity filtered = response("被过滤的回答");
        filtered.setMeta(ChatResponseEntity.Meta.builder().finishReason(ChatResponseEntity.FinishReason.CONTENT_FILTER).build());
        return Stream.of(null, ChatResponseEntity.builder().build(), response(" \n "), tools, truncated, filtered);
    }

    @Test
    void endpointReturnsConversationIdAndTranslatesProviderFailure() throws Exception {
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new AskAiController(service))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        // 请求里即便夹带 modelId 也不再采信：模型只有设置里的旁路模型一个来源。
        mvc.perform(post("/model/ask-ai").contentType(APPLICATION_JSON)
                        .content("{\"selection\":\"batching\",\"sourceKind\":\"message\",\"sourceRole\":\"user\","
                                + "\"sessionTitle\":\"排查\",\"locale\":\"zh-CN\",\"modelId\":\"9007199254740993\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(1))
                .andExpect(jsonPath("$.data.answer").value("这段指的是把请求合并发送。"))
                .andExpect(jsonPath("$.data.conversationId").isNotEmpty());
        ArgumentCaptor<List<Message>> messages = messagesCaptor();
        verify(chat).call(any(), anyMap(), messages.capture());
        assertTrue(systemText(messages.getValue()).contains("Simplified Chinese"),
                "界面语言必须能从请求体一路传到系统提示");
        verify(models, atLeastOnce()).bypassRuntimeModel(BYPASS_MODEL_ID, current);
        verify(models, never()).runtimeConfig(eq(9007199254740993L), any());

        when(chat.call(any(), anyMap(), anyList())).thenThrow(new IllegalStateException("provider-secret"));
        mvc.perform(post("/model/ask-ai").contentType(APPLICATION_JSON).content("{\"selection\":\"batching\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.errMsg").value("问 AI 失败，请检查模型连接后重试"));
    }

    @Test
    void clearEndpointDropsTheStoredConversation() throws Exception {
        String conversationId = service.ask(firstTurnQuery()).conversationId();
        assertFalse(conversations.history(conversationId).isEmpty());
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new AskAiController(service))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        mvc.perform(post("/model/ask-ai/clear").contentType(APPLICATION_JSON)
                        .content("{\"conversationId\":\"" + conversationId + "\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(1));
        assertTrue(conversations.history(conversationId).isEmpty(), "清除后这段对话的历史必须没了");
    }

    @Test
    @SuppressWarnings("unchecked")
    void rendersDynamicSessionHeaderFromSessionIdOrFallsBackToConversationId() {
        when(models.bypassRuntimeModel(BYPASS_MODEL_ID, current)).thenReturn(new RuntimeModel(
                TextModelConfig.builder().baseUrl("https://example.invalid/v1").apiKey("test-key").modelName("text-model").build(),
                false, ModelCapability.CHAT,
                new RuntimeModel.HeaderTemplates(Map.of("x-opencode-session", "{{sessionId}}"), Map.of())));

        service.ask(new AskAiQuery("batching", "message", "assistant", null, null, null, null, null, "42", null));
        AskAiResult withoutSession = service.ask(firstTurnQuery());

        ArgumentCaptor<Map<String, String>> headers = ArgumentCaptor.forClass(Map.class);
        verify(chat, times(2)).call(any(), headers.capture(), anyList());
        assertEquals(Map.of("x-opencode-session", "42"), headers.getAllValues().get(0),
                "前端带了当前会话标识时，动态头必须用该会话标识渲染");
        assertEquals(Map.of("x-opencode-session", withoutSession.conversationId()), headers.getAllValues().get(1),
                "未带来源会话标识时，动态头必须回落到本次问 AI 的 conversationId");
    }

    private static AskAiQuery firstTurnQuery() {
        return new AskAiQuery("batching", "message", "assistant", null, null, null, null, null);
    }

    @SuppressWarnings("unchecked")
    private static ArgumentCaptor<List<Message>> messagesCaptor() {
        return ArgumentCaptor.forClass(List.class);
    }

    private static String systemText(List<Message> messages) {
        assertInstanceOf(SystemMessageEntity.class, messages.getFirst(), "第一条必须是系统消息");
        return messages.getFirst().text();
    }

    private static ChatResponseEntity response(String text) {
        return ChatResponseEntity.builder().aiMessageEntity(AiMessageEntity.builder().text(text).build()).build();
    }
}
