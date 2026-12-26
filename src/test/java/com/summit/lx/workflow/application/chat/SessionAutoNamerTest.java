package com.summit.lx.workflow.application.chat;

import com.summit.core.conf.TextModelConfig;
import com.summit.core.conversation.api.ChatResponseEntity;
import com.summit.core.conversation.message.AiMessageEntity;
import com.summit.lx.model.application.service.ModelService;
import com.summit.lx.model.application.service.SingleTurnChat;
import com.summit.lx.model.application.vo.RuntimeModel;
import com.summit.lx.model.domain.model.ModelCapability;
import com.summit.lx.session.domain.repo.SessionRepository;
import com.summit.lx.user_configs.application.service.SettingsProvider;
import com.summit.lx.user_configs.application.vo.BypassSettings;
import com.summit.lx.user_configs.application.vo.SettingsView;
import com.summit.lx.workflow.infrastructure.stream.AgentEventPublisher;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link SessionAutoNamer} 旁路思考强度透传验证：避免硬编码预设档位覆盖自定义设置。
 */
class SessionAutoNamerTest {

    private final SingleTurnChat singleTurnChat = mock(SingleTurnChat.class);
    private final ModelService modelService = mock(ModelService.class);
    private final SettingsProvider settingsProvider = mock(SettingsProvider.class);
    private final SessionRepository sessionRepository = mock(SessionRepository.class);
    private final AgentEventPublisher sseEventPublisher = mock(AgentEventPublisher.class);

    private final SessionAutoNamer namer = new SessionAutoNamer(
            singleTurnChat, modelService, settingsProvider, sessionRepository, sseEventPublisher);

    @Test
    @SuppressWarnings("unchecked")
    void preservesBypassReasoningEffortInsteadOfOverridingWithNone() {
        long sessionId = 100L;
        long bypassModelId = 7L;
        SettingsView settings = SettingsView.builder()
                .modelId(bypassModelId)
                .maxTokens(258000)
                .reasoningEffort("low")
                .teamSize(10)
                .bypass(new BypassSettings(bypassModelId, "off", false, false, true, false))
                .build();
        when(settingsProvider.current()).thenReturn(Optional.of(settings));
        when(modelService.bypassRuntimeModel(bypassModelId, settings)).thenReturn(new RuntimeModel(TextModelConfig.builder()
                .baseUrl("https://example.invalid/v1")
                .apiKey("test-key")
                .modelName("deepseek/deepseek-v4.1-flash")
                .reasoningEffort("off")
                .build(), false, ModelCapability.CHAT,
                new RuntimeModel.HeaderTemplates(Map.of("X-Session", "{{sessionId}}"), Map.of())));
        ChatResponseEntity response = ChatResponseEntity.builder()
                .aiMessageEntity(AiMessageEntity.builder().text("自动命名报错排查").build())
                .build();
        when(singleTurnChat.call(any(), any(), any(), eq("定位自动命名报错"))).thenReturn(response);
        when(sessionRepository.renameAuto(sessionId, "自动命名报错排查")).thenReturn(true);

        namer.run(sessionId, "定位自动命名报错");

        ArgumentCaptor<TextModelConfig> configCaptor = ArgumentCaptor.forClass(TextModelConfig.class);
        ArgumentCaptor<Map<String, String>> headersCaptor = ArgumentCaptor.forClass(Map.class);
        verify(singleTurnChat).call(configCaptor.capture(), headersCaptor.capture(), any(), eq("定位自动命名报错"));
        TextModelConfig sent = configCaptor.getValue();
        assertEquals("off", sent.getReasoningEffort());
        assertFalse(sent.isReturnThinking());
        assertFalse(sent.isSendThinking());
        assertEquals(1024, sent.getMaxTokens());
        assertEquals(Duration.ofSeconds(15), sent.getTimeout());
        assertEquals(Map.of("X-Session", "100"), headersCaptor.getValue(),
                "旁路模型的动态请求头必须按本次会话标识渲染后随请求下发");

        verify(sessionRepository).renameAuto(sessionId, "自动命名报错排查");
        verify(sseEventPublisher).publishBusiness(
                sessionId,
                SessionAutoNamer.EVENT_NAME,
                new SessionAutoNamer.SessionRenamed(Long.toString(sessionId), "自动命名报错排查"));
    }
}
