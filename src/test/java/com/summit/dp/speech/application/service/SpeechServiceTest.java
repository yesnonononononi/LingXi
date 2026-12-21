package com.summit.dp.speech.application.service;

import com.summit.core.agent.Audio;
import com.summit.core.agent.GeneratedAttachments;
import com.summit.core.conf.AudioModelConfig;
import com.summit.core.conversation.api.ChatResponseEntity;
import com.summit.core.exception.NonRetriableModelException;
import com.summit.core.model.ModelGateway;
import com.summit.core.model.ModelProtocol;
import com.summit.core.model.audio.Transcription;
import com.summit.core.model.command.SpeechCommand;
import com.summit.core.model.command.TranscriptionCommand;
import com.summit.ddd.application.vo.Result;
import com.summit.dp.model.application.service.ModelService;
import com.summit.dp.model.application.vo.ModelConfigVO;
import com.summit.dp.model.application.vo.RuntimeModel;
import com.summit.dp.model.domain.model.ModelCapability;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.model.TranscriptionMode;
import com.summit.dp.speech.application.vo.SpeechAudioVO;
import com.summit.dp.user_configs.application.service.SettingsProvider;
import com.summit.dp.user_configs.application.vo.SettingsView;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 朗读与语音输入：挑哪一路模型、正文怎么截断、录音参数怎么归一。 */
class SpeechServiceTest {
    private static final long SPEECH_MODEL_ID = 11L;
    private static final long TRANSCRIPTION_MODEL_ID = 12L;

    private final ModelService models = mock(ModelService.class);
    private final SettingsProvider settings = mock(SettingsProvider.class);
    private final ModelGateway gateway = mock(ModelGateway.class);
    private final SpeechService service = new SpeechService(models, settings, gateway);

    /** 网关收到的命令：断言的是业务交出去的话，不是厂商实现怎么发请求。 */
    private final List<SpeechCommand> spoken = new ArrayList<>();
    private final List<TranscriptionCommand> transcribed = new ArrayList<>();

    private final SettingsView current = SettingsView.builder()
            .speechModelId(SPEECH_MODEL_ID).transcriptionModelId(TRANSCRIPTION_MODEL_ID).build();

    @BeforeEach
    void configure() throws Exception {
        when(settings.current()).thenReturn(Optional.of(current));
        when(models.findById(SPEECH_MODEL_ID)).thenReturn(Result.success(modelOf(SPEECH_MODEL_ID, ModelCapability.AUDIO_SPEECH)));
        when(models.findById(TRANSCRIPTION_MODEL_ID))
                .thenReturn(Result.success(modelOf(TRANSCRIPTION_MODEL_ID, ModelCapability.AUDIO_TRANSCRIPTION)));
        when(models.resolveRuntimeConfig(eq(SPEECH_MODEL_ID), any()))
                .thenReturn(new RuntimeModel(audioConfig(), false, ModelCapability.AUDIO_SPEECH));
        when(models.resolveRuntimeConfig(eq(TRANSCRIPTION_MODEL_ID), any()))
                .thenReturn(new RuntimeModel(audioConfig(), false, ModelCapability.AUDIO_TRANSCRIPTION));
        when(gateway.invoke(any(), eq(SpeechCommand.class), any())).thenAnswer(call -> {
            spoken.add(SpeechServiceTest.<SpeechCommand>command(call.getArgument(2)));
            return responseWith(Audio.from("YXVkaW8=", "audio/mpeg"));
        });
        when(gateway.invoke(any(), eq(TranscriptionCommand.class), any())).thenAnswer(call -> {
            transcribed.add(SpeechServiceTest.<TranscriptionCommand>command(call.getArgument(2)));
            return new Transcription("你好世界", 1.5, null);
        });
    }

    @Test
    void synthesizeReturnsTheProvidersAudioAndCapsTheText() {
        SpeechAudioVO audio = service.synthesize("  你好  ");

        assertEquals("YXVkaW8=", audio.base64Data());
        assertEquals("audio/mpeg", audio.mimeType());
        assertEquals("你好", spoken.getLast().text());

        service.synthesize("字".repeat(SpeechService.MAX_SPEECH_CHARS + 50));
        assertEquals(SpeechService.MAX_SPEECH_CHARS, spoken.getLast().text().length());
        // 两次朗读只打两次网关：截断发生在业务侧，不额外重发。
        assertEquals(2, spoken.size());
    }

    @Test
    void missingSelectionAndWrongPurposesAreReportedBeforeAnyCall() {
        when(settings.current()).thenReturn(Optional.of(SettingsView.builder().build()));
        assertThrows(ClientException.class, () -> service.synthesize("hi"));

        // 朗读只收「语音合成」行：拿一条文本行或转写行都要在调用前就被拦下
        when(settings.current()).thenReturn(Optional.of(current));
        when(models.findById(SPEECH_MODEL_ID)).thenReturn(Result.success(modelOf(SPEECH_MODEL_ID, ModelCapability.CHAT)));
        assertThrows(ClientException.class, () -> service.synthesize("hi"));
        MultipartFile file = new MockMultipartFile("file", "a.webm", "audio/webm", new byte[]{1});
        when(models.findById(TRANSCRIPTION_MODEL_ID))
                .thenReturn(Result.success(modelOf(TRANSCRIPTION_MODEL_ID, ModelCapability.AUDIO_SPEECH)));
        assertThrows(ClientException.class, () -> service.transcribe(file));
        verifyNoInteractions(gateway);
    }

    @Test
    void transcribeNormalizesTheContainerAndReturnsTheText() {
        MultipartFile file = new MockMultipartFile("file", "recording.webm",
                "audio/webm;codecs=opus", new byte[]{1, 2, 3});

        assertEquals("你好世界", service.transcribe(file));

        Audio audio = transcribed.getLast().audio();
        assertEquals("audio/webm", audio.mimeType());
        assertArrayEquals(new byte[]{1, 2, 3}, Base64.getDecoder().decode(audio.getBase64Data()));
    }

    @Test
    void emptyRecordingAndEmptyTranscriptAreRejected() throws Exception {
        assertThrows(ClientException.class, () -> service.transcribe(
                new MockMultipartFile("file", "empty.webm", "audio/webm", new byte[0])));

        when(gateway.invoke(any(), eq(TranscriptionCommand.class), any()))
                .thenReturn(new Transcription("   ", null, null));
        assertThrows(ClientException.class, () -> service.transcribe(
                new MockMultipartFile("file", "silence.webm", "audio/webm", new byte[]{1})));
    }

    @Test
    void speechWithoutAudioIsATerminalFailure() throws Exception {
        when(gateway.invoke(any(), eq(SpeechCommand.class), any())).thenReturn(ChatResponseEntity.builder().build());
        assertThrows(ClientException.class, () -> service.synthesize("hi"));
    }

    /** 厂商异常必须原样冒泡：改用通用文案会把「模型未配置」这类可处置的原因对用户藏起来。 */
    @Test
    void providerFailurePropagatesWithItsOriginalMessage() throws Exception {
        String providerMessage = "Audio speech failed with HTTP 404: 当前请求可用的分组中未配置模型 gemini-2.5-flash";
        when(gateway.invoke(any(), eq(SpeechCommand.class), any()))
                .thenThrow(new NonRetriableModelException(providerMessage, null));

        NonRetriableModelException thrown = assertThrows(NonRetriableModelException.class,
                () -> service.synthesize("你好"));
        assertEquals(providerMessage, thrown.getMessage());
    }

    /** 本地一路必须在云端 modelId 校验之前分流：没配云端语音模型也该能走本地。 */
    @Test
    void localModeRoutesToTheEngineEvenWithoutACloudModel() {
        LocalSpeechEngine engine = mock(LocalSpeechEngine.class);
        SpeechService local = new SpeechService(models, settings, gateway, engine);
        when(settings.current()).thenReturn(Optional.of(SettingsView.builder()
                .transcriptionMode(TranscriptionMode.LOCAL)
                .localTranscriptionModelId("whisper-tiny")
                .transcriptionLanguage("zh").build()));
        when(engine.transcribe(any(byte[].class), eq("whisper-tiny"), eq("zh"))).thenReturn(" 本地识别 ");
        MultipartFile file = new MockMultipartFile("file", "a.wav", "audio/wav", new byte[]{1, 2});

        assertEquals("本地识别", local.transcribe(file));
        verifyNoInteractions(gateway);
    }

    /** 本地朗读一路同样在云端 speechModelId 校验之前分流，返回 WAV 内联音频。 */
    @Test
    void localSpeechModeRoutesToTheEngineEvenWithoutACloudModel() {
        LocalSpeechEngine engine = mock(LocalSpeechEngine.class);
        SpeechService local = new SpeechService(models, settings, gateway, engine);
        byte[] wavBytes = new byte[]{82, 73, 70, 70};
        when(settings.current()).thenReturn(Optional.of(SettingsView.builder()
                .speechMode(TranscriptionMode.LOCAL)
                .localSpeechModelId("vits-melo-tts-zh_en").build()));
        when(engine.synthesize("你好", "vits-melo-tts-zh_en")).thenReturn(wavBytes);

        SpeechAudioVO audio = local.synthesize("  你好  ");

        assertEquals(Base64.getEncoder().encodeToString(wavBytes), audio.base64Data());
        assertEquals("audio/wav", audio.mimeType());
        verifyNoInteractions(gateway);
    }

    /** 云端一路只把所选语言透传进去，不另起一套识别参数。 */
    @Test
    void cloudTranscriptionPassesTheSelectedLanguage() {
        when(settings.current()).thenReturn(Optional.of(SettingsView.builder()
                .transcriptionModelId(TRANSCRIPTION_MODEL_ID).transcriptionLanguage("ja").build()));

        service.transcribe(new MockMultipartFile("file", "a.webm", "audio/webm", new byte[]{1}));

        assertEquals("ja", transcribed.getLast().options().language());
    }

    /** 朗读前清理常见 Markdown 标记，同时保留链接文本、代码内容与合法下划线/乘号。 */
    @Test
    void synthesizeStripsMarkdownBeforeCloudAndLocalCalls() {
        String markdown = """
                ## 结论
                > 日本首相是**高市早苗**，1961 年 3 月 7 日出生，*今年 65 岁*。
                
                - 访问 [chat.deepseek.com](https://chat.deepseek.com/a/chat/s/123) 查看 `foo_bar`
                - 计算 3 * 4，保留 ![示意图](https://example.test/a.png) 和 ~~旧说法~~
                ```text
                内容由 AI 生成
                ```
                ---
                | 键 | 值 |
                | --- | --- |
                | 状态 | 完成<br/>正常 |
                """;
        String expected = """
                结论
                日本首相是高市早苗，1961 年 3 月 7 日出生，今年 65 岁。

                访问 chat.deepseek.com 查看 foo_bar
                计算 3 * 4，保留 示意图 和 旧说法
                内容由 AI 生成
                键 ， 值
                状态 ， 完成
                正常""";

        service.synthesize(markdown);
        assertEquals(expected, spoken.getLast().text());

        LocalSpeechEngine engine = mock(LocalSpeechEngine.class);
        SpeechService local = new SpeechService(models, settings, gateway, engine);
        when(settings.current()).thenReturn(Optional.of(SettingsView.builder()
                .speechMode(TranscriptionMode.LOCAL)
                .localSpeechModelId("vits-melo-tts-zh_en").build()));
        when(engine.synthesize(expected, "vits-melo-tts-zh_en")).thenReturn(new byte[]{1, 2, 3, 4});
        assertEquals("audio/wav", local.synthesize(markdown).mimeType());

        when(settings.current()).thenReturn(Optional.of(current));
        assertThrows(ClientException.class, () -> service.synthesize("```\n```\n---\n| --- | --- |"));
    }

    private static ModelConfigVO modelOf(Long id, ModelCapability capability) {
        return ModelConfigVO.builder().id(id).capability(capability).build();
    }

    /** 语音行只声明线路协议：端点与凭据由设置里的连接给出。 */
    private static AudioModelConfig audioConfig() {
        return AudioModelConfig.builder().protocol(ModelProtocol.OPENAI).build();
    }

    @SuppressWarnings("unchecked")
    private static <C> C command(Object supplier) {
        return ((Supplier<C>) supplier).get();
    }

    private static ChatResponseEntity responseWith(Audio audio) {
        return ChatResponseEntity.builder()
                .meta(ChatResponseEntity.Meta.builder()
                        .attachments(GeneratedAttachments.ofAudios(List.of(audio)))
                        .build())
                .build();
    }
}
