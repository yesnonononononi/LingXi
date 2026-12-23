package com.summit.lx.speech.application.service;

import com.summit.core.agent.Audio;
import com.summit.core.conf.AudioModelConfig;
import com.summit.core.conversation.api.ChatResponseEntity;
import com.summit.core.model.ModelGateway;
import com.summit.core.model.audio.AudioGenerationOptions;
import com.summit.core.model.audio.Transcription;
import com.summit.core.model.audio.TranscriptionOptions;
import com.summit.core.model.command.SpeechCommand;
import com.summit.core.model.command.TranscriptionCommand;
import com.summit.lx.model.application.service.ModelService;
import com.summit.lx.model.application.vo.ModelConfigVO;
import com.summit.lx.model.application.vo.RuntimeModel;
import com.summit.lx.model.domain.model.ModelCapability;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.model.TranscriptionMode;
import com.summit.lx.speech.application.vo.SpeechAudioVO;
import com.summit.lx.user_configs.application.service.SettingsProvider;
import com.summit.lx.user_configs.application.vo.SettingsView;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.Duration;
import java.util.Base64;
import java.util.List;

/**
 * 语音能力：把一轮回复的正文读出来（合成），或把一段录音转成文本（识别）。
 *
 * <p>模型一律是用户在「其它模型配置 · 语音模型」里选中的那一行，与对话模型无关；
 * 未选择时给中文终态，不回落任何默认模型 —— 猜一个模型名只会在调用时才失败。</p>
 */
@Service
@Slf4j
public class SpeechService {

    /** 一次朗读的正文上限：再长就只读前面这一段，而不是让整条消息读不了。 */
    static final int MAX_SPEECH_CHARS = 4000;
    /** 录音上限；multipart 层给到 25MB，业务上限留出封装余量。 */
    static final long MAX_TRANSCRIPTION_BYTES = 20L * 1024 * 1024;

    private final ModelService modelService;
    private final SettingsProvider settingsProvider;
    private final ModelGateway modelGateway;
    private final LocalSpeechEngine localSpeechEngine;

    @Autowired
    public SpeechService(ModelService modelService,
                         SettingsProvider settingsProvider,
                         ModelGateway modelGateway,
                         LocalSpeechEngine localSpeechEngine) {
        this.modelService = modelService;
        this.settingsProvider = settingsProvider;
        this.modelGateway = modelGateway;
        this.localSpeechEngine = localSpeechEngine;
    }

    /** 仅云端模式的直构入口（供未挂载本地引擎的单测使用）。 */
    public SpeechService(ModelService modelService,
                         SettingsProvider settingsProvider,
                         ModelGateway modelGateway) {
        this(modelService, settingsProvider, modelGateway, null);
    }

    /**
     * 把一段正文读成音频。
     *
     * @param text 待朗读的正文，超长按 {@link #MAX_SPEECH_CHARS} 截断
     * @return 内联音频与 MIME
     */
    public SpeechAudioVO synthesize(String text) {
        String speechText = clip(SpeechTextCleaner.clean(text));
        throwIf(speechText.isBlank(), "没有可朗读的正文");
        SettingsView settings = settingsProvider.current().orElse(null);
        if (settings != null && settings.speechMode() == TranscriptionMode.LOCAL) {
            return synthesizeLocally(speechText, settings);
        }
        Long modelId = settings == null ? null : settings.speechModelId();
        throwIf(modelId == null, "请先在「其它模型配置」中选择朗读模型");

        AudioModelConfig config = audioConfig(modelId, settings, ModelCapability.AUDIO_SPEECH, "朗读模型");
        // 厂商异常（ModelException 家族）不在这里吞：交给全局 handler 原样回传 message，
        // 换成通用文案会让「模型未配置」这类可判定的原因对用户不可见。
        ChatResponseEntity response = speak(config, speechText);
        List<Audio> audios = response == null || response.getMeta() == null
                ? List.of() : response.getMeta().getAudios();
        throwIf(audios.isEmpty() || audios.getFirst().getBase64Data() == null, "朗读模型没有返回音频，请重试");
        Audio audio = audios.getFirst();
        return new SpeechAudioVO(audio.getBase64Data(), audio.mimeType());
    }

    /**
     * 把一段录音转成文本。
     *
     * @param file 表单里的录音文件（MediaRecorder 产的 webm/ogg/wav）
     * @return 识别出的文本
     */
    public String transcribe(MultipartFile file) {
        throwIf(file == null || file.isEmpty(), "没有收到录音数据");
        throwIf(file.getSize() > MAX_TRANSCRIPTION_BYTES, "录音过大（上限 20MB），请缩短后重试");
        SettingsView settings = settingsProvider.current().orElse(null);
        // 本地模式分流必须在云端 modelId 与 AUDIO_TRANSCRIPTION 校验之前执行，
        // 否则未配置云端语音模型时本地模式会被错误拦截。
        if (settings != null && settings.transcriptionMode() == TranscriptionMode.LOCAL) {
            return transcribeLocally(file, settings);
        }
        Long modelId = settings == null ? null : settings.transcriptionModelId();
        throwIf(modelId == null, "请先在「其它模型配置」中选择语音输入模型");

        byte[] data = readRecordingBytes(file);
        AudioModelConfig config = audioConfig(modelId, settings, ModelCapability.AUDIO_TRANSCRIPTION, "语音输入模型");
        TranscriptionOptions options = transcriptionOptions(settings == null ? null : settings.transcriptionLanguage());
        // 同朗读：厂商异常交给全局 handler，不在这里改写成通用文案。
        Transcription transcription = transcribe(config, Audio.from(Base64.getEncoder().encodeToString(data), mimeOf(file)),
                options);
        throwIf(transcription == null || transcription.text() == null || transcription.text().isBlank(),
                "没有识别到语音内容，请再说一次");
        return transcription.text().strip();
    }

    /** 本地朗读一路：模型没选是设置问题，其余（是否已安装、运行时是否就绪）由引擎自己给终态。 */
    private SpeechAudioVO synthesizeLocally(String speechText, SettingsView settings) {
        String localModelId = settings.localSpeechModelId();
        throwIf(localModelId == null || localModelId.isBlank(),
                "请先在「其它模型配置」中下载并选择本地朗读模型");
        byte[] wavBytes = localSpeechEngine.synthesize(speechText, localModelId);
        throwIf(wavBytes == null || wavBytes.length == 0, "朗读模型没有返回音频，请重试");
        return new SpeechAudioVO(Base64.getEncoder().encodeToString(wavBytes), "audio/wav");
    }

    /** 本地一路：模型没选是设置问题，其余（是否已安装、语言是否受支持）由引擎自己给终态，不在这里重复判。 */
    private String transcribeLocally(MultipartFile file, SettingsView settings) {
        String localModelId = settings.localTranscriptionModelId();
        throwIf(localModelId == null || localModelId.isBlank(),
                "请先在「其它模型配置」中下载并选择本地语音模型");
        String text = localSpeechEngine.transcribe(
                readRecordingBytes(file), localModelId, settings.transcriptionLanguage());
        throwIf(text == null || text.isBlank(), "没有识别到语音内容，请再说一次");
        return text.strip();
    }

    private byte[] readRecordingBytes(MultipartFile file) {
        try {
            return file.getBytes();
        } catch (IOException failure) {
            log.warn("读取录音失败: size={}", file.getSize(), failure);
            throw new ClientException("读取录音失败，请重试");
        }
    }

    private static TranscriptionOptions transcriptionOptions(String language) {
        if (language == null || language.isBlank()) {
            return TranscriptionOptions.EMPTY;
        }
        return TranscriptionOptions.builder().language(language.strip()).build();
    }

    /**
     * 解析出这一路语音要用的连接配置。
     *
     * <p>重试固定为 0：一次点击只发一次请求，失败直接给终态，重试会在用户已经看不到进度时重复计费。
     * 超时固定 2 分钟：朗读长文与识别长录音都可能远超过对话的超时预算，这里按语音的量级给。</p>
     */
    private AudioModelConfig audioConfig(Long modelId, SettingsView settings, ModelCapability expected, String label) {
        ModelConfigVO model = modelService.findById(modelId).getData();
        throwIf(model == null || model.getCapability() != expected,
                label + "的接口用途不对应，请重新选择模型");
        RuntimeModel runtime = modelService.resolveRuntimeConfig(modelId, settings);
        return runtime.audioConfig().toBuilder().maxRetries(0).timeout(Duration.ofMinutes(2)).build();
    }

    /**
     * 两路语音各自的调用：路由、重试、中断与用量结算在框架网关与 invoker 里，这里不另起一套。
     *
     * <p>厂商异常原样上抛，只把受检异常包一层 —— 吞掉它们会让用户看不到「模型未配置」这类可判定的原因。</p>
     */
    private ChatResponseEntity speak(AudioModelConfig config, String text) {
        try {
            return modelGateway.invoke(config, SpeechCommand.class,
                    () -> SpeechCommand.builder().text(text).audioOptions(AudioGenerationOptions.EMPTY).build());
        } catch (RuntimeException error) {
            throw error;
        } catch (Exception error) {
            throw new IllegalStateException("语音合成失败", error);
        }
    }

    private Transcription transcribe(AudioModelConfig config, Audio audio, TranscriptionOptions options) {
        try {
            return modelGateway.invoke(config, TranscriptionCommand.class,
                    () -> TranscriptionCommand.builder().audio(audio).options(options).build());
        } catch (RuntimeException error) {
            throw error;
        } catch (Exception error) {
            throw new IllegalStateException("语音识别失败", error);
        }
    }

    /** 录音容器取自上传头的 MIME，去掉 {@code codecs} 之类的参数才是模型认识的类型。 */
    private static String mimeOf(MultipartFile file) {
        String contentType = file.getContentType();
        if (contentType == null || contentType.isBlank()) {
            return "audio/webm";
        }
        int separator = contentType.indexOf(';');
        return (separator < 0 ? contentType : contentType.substring(0, separator)).trim();
    }

    private static String clip(String text) {
        if (text == null) {
            return "";
        }
        String stripped = text.strip();
        return stripped.length() > MAX_SPEECH_CHARS ? stripped.substring(0, MAX_SPEECH_CHARS) : stripped;
    }

    private void throwIf(boolean condition, String err) {
        if (condition) throw new ClientException(err);
    }
}
