package com.summit.dp.speech.application.service;

import com.summit.core.agent.Audio;
import com.summit.core.agent.GeneratedAttachments;
import com.summit.core.conf.ModelConfig;
import com.summit.core.conversation.api.ChatResponseEntity;
import com.summit.core.exception.NonRetriableModelException;
import com.summit.core.model.ModelProtocol;
import com.summit.core.model.ModelProviderRegistry;
import com.summit.core.model.audio.AudioGenerationOptions;
import com.summit.core.model.audio.AudioModel;
import com.summit.core.model.audio.Transcription;
import com.summit.core.model.audio.TranscriptionOptions;
import com.summit.ddd.application.vo.Result;
import com.summit.dp.model.application.service.ModelService;
import com.summit.dp.model.application.vo.ModelConfigVO;
import com.summit.dp.model.domain.model.ModelCapability;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.speech.application.vo.SpeechAudioVO;
import com.summit.dp.user_configs.application.service.SettingsProvider;
import com.summit.dp.user_configs.application.vo.SettingsView;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

import java.util.Base64;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 朗读与语音输入：挑哪一路模型、正文怎么截断、录音参数怎么归一。 */
class SpeechServiceTest {
    private static final long SPEECH_MODEL_ID = 11L;
    private static final long TRANSCRIPTION_MODEL_ID = 12L;

    private final ModelService models = mock(ModelService.class);
    private final SettingsProvider settings = mock(SettingsProvider.class);
    @SuppressWarnings("unchecked")
    private final ModelProviderRegistry<AudioModel> providers = mock(ModelProviderRegistry.class);
    private final AudioModel audioModel = mock(AudioModel.class);
    private final SpeechService service = new SpeechService(models, settings, providers);

    private final SettingsView current = SettingsView.builder()
            .speechModelId(SPEECH_MODEL_ID).transcriptionModelId(TRANSCRIPTION_MODEL_ID).build();

    @BeforeEach
    void configure() {
        when(settings.current()).thenReturn(Optional.of(current));
        when(models.findById(SPEECH_MODEL_ID)).thenReturn(Result.success(modelOf(SPEECH_MODEL_ID, ModelCapability.AUDIO_SPEECH)));
        when(models.findById(TRANSCRIPTION_MODEL_ID))
                .thenReturn(Result.success(modelOf(TRANSCRIPTION_MODEL_ID, ModelCapability.AUDIO_TRANSCRIPTION)));
        when(models.runtimeConfig(eq(SPEECH_MODEL_ID), any()))
                .thenReturn(ModelConfig.builder().protocol(ModelProtocol.OPENAI).build());
        when(models.runtimeConfig(eq(TRANSCRIPTION_MODEL_ID), any()))
                .thenReturn(ModelConfig.builder().protocol(ModelProtocol.OPENAI).build());
        when(providers.create(any())).thenReturn(audioModel);
    }

    private static ModelConfigVO modelOf(Long id, ModelCapability capability) {
        return ModelConfigVO.builder().id(id).capability(capability).build();
    }

    @Test
    void synthesizeReturnsTheProvidersAudioAndCapsTheText() {
        when(audioModel.speech(anyString(), any())).thenReturn(responseWith(Audio.from("YXVkaW8=", "audio/mpeg")));

        SpeechAudioVO audio = service.synthesize("  你好  ");

        assertEquals("YXVkaW8=", audio.base64Data());
        assertEquals("audio/mpeg", audio.mimeType());
        ArgumentCaptor<String> text = ArgumentCaptor.forClass(String.class);
        verify(audioModel).speech(text.capture(), eq(AudioGenerationOptions.EMPTY));
        assertEquals("你好", text.getValue());

        service.synthesize("字".repeat(SpeechService.MAX_SPEECH_CHARS + 50));
        verify(audioModel, times(2)).speech(text.capture(), any());
        assertEquals(SpeechService.MAX_SPEECH_CHARS, text.getValue().length());
    }

    @Test
    void missingSelectionAndWrongPurposesAreReportedBeforeAnyCall() {
        when(settings.current()).thenReturn(Optional.of(SettingsView.builder().build()));
        assertThrows(ClientException.class, () -> service.synthesize("hi"));

        // 朗读只收「语音合成」行：拿一条文本行或转写行都要在调用前就被拦下
        when(settings.current()).thenReturn(Optional.of(current));
        when(models.findById(SPEECH_MODEL_ID)).thenReturn(Result.success(modelOf(SPEECH_MODEL_ID, ModelCapability.CHAT)));
        assertThrows(ClientException.class, () -> service.synthesize("hi"));
        MockMultipartFile file = new MockMultipartFile("file", "a.webm", "audio/webm", new byte[]{1});
        when(models.findById(TRANSCRIPTION_MODEL_ID))
                .thenReturn(Result.success(modelOf(TRANSCRIPTION_MODEL_ID, ModelCapability.AUDIO_SPEECH)));
        assertThrows(ClientException.class, () -> service.transcribe(file));
        verifyNoInteractions(providers);
    }

    @Test
    void transcribeNormalizesTheContainerAndReturnsTheText() {
        when(audioModel.transcribe(any(), any())).thenReturn(new Transcription("你好世界", 1.5, null));
        MultipartFile file = new MockMultipartFile("file", "recording.webm",
                "audio/webm;codecs=opus", new byte[]{1, 2, 3});

        assertEquals("你好世界", service.transcribe(file));

        ArgumentCaptor<Audio> audio = ArgumentCaptor.forClass(Audio.class);
        verify(audioModel).transcribe(audio.capture(), eq(TranscriptionOptions.EMPTY));
        assertEquals("audio/webm", audio.getValue().mimeType());
        assertArrayEquals(new byte[]{1, 2, 3}, Base64.getDecoder().decode(audio.getValue().getBase64Data()));
    }

    @Test
    void emptyRecordingAndEmptyTranscriptAreRejected() {
        assertThrows(ClientException.class, () -> service.transcribe(
                new MockMultipartFile("file", "empty.webm", "audio/webm", new byte[0])));

        when(audioModel.transcribe(any(), any())).thenReturn(new Transcription("   ", null, null));
        assertThrows(ClientException.class, () -> service.transcribe(
                new MockMultipartFile("file", "silence.webm", "audio/webm", new byte[]{1})));
    }

    @Test
    void speechWithoutAudioIsATerminalFailure() {
        when(audioModel.speech(anyString(), any())).thenReturn(ChatResponseEntity.builder().build());
        assertThrows(ClientException.class, () -> service.synthesize("hi"));
    }

    /** 厂商异常必须原样冒泡：改用通用文案会把「模型未配置」这类可处置的原因对用户藏起来。 */
    @Test
    void providerFailurePropagatesWithItsOriginalMessage() {
        String providerMessage = "Audio speech failed with HTTP 404: 当前请求可用的分组中未配置模型 gemini-2.5-flash";
        when(audioModel.speech(anyString(), any()))
                .thenThrow(new NonRetriableModelException(providerMessage, null));

        NonRetriableModelException thrown = assertThrows(NonRetriableModelException.class,
                () -> service.synthesize("你好"));
        assertEquals(providerMessage, thrown.getMessage());
    }

    private static ChatResponseEntity responseWith(Audio audio) {
        return ChatResponseEntity.builder()
                .meta(ChatResponseEntity.Meta.builder()
                        .attachments(GeneratedAttachments.ofAudios(List.of(audio)))
                        .build())
                .build();
    }
}
