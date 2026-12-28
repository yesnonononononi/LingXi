package com.summit.lx.workflow.infrastructure.memory;

import com.summit.core.conf.TextModelConfig;
import com.summit.core.conversation.api.ChatResponseEntity;
import com.summit.core.conversation.message.AiMessageEntity;
import com.summit.lx.model.application.service.ModelService;
import com.summit.lx.model.application.service.SingleTurnChat;
import com.summit.lx.model.application.vo.RuntimeModel;
import com.summit.lx.shared.model.ModelHeaderTemplates;
import com.summit.lx.user_configs.application.service.SettingsProvider;
import com.summit.lx.user_configs.application.vo.BypassSettings;
import com.summit.lx.user_configs.application.vo.SettingsView;
import com.summit.lx.user_configs.domain.model.BypassFeature;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Optional;

/**
 * 旁路记忆模型调用门面：统一读取旁路模型并执行无工具的同步文本生成。
 *
 * <p>判据只有 {@link BypassSettings#active}：开关开着但旁路模型没配时直接跳过，
 * 不静默回落到对话模型 —— 否则旁路调用会悄悄花在对话模型的预算上。</p>
 *
 * <p>功能由调用方指定：旁路模型只有一个，但每个用途各有一个开关，
 * 在门面里写死某一个开关就会让另一个用途永远发不出去。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CompactModelClient {

    private static final int COMPACT_MAX_TOKENS = 4096;
    private static final Duration COMPACT_TIMEOUT = Duration.ofSeconds(60);

    private final SettingsProvider settingsProvider;
    private final ModelService modelService;
    private final SingleTurnChat singleTurnChat;

    /** 该旁路功能此刻是否真的会发起调用：开关开着且旁路模型已配置。 */
    public boolean isActive(BypassFeature feature) {
        return settingsProvider.current().map(settings -> settings.bypass().active(feature)).orElse(false);
    }

    /**
     * 使用旁路模型执行一次同步文本生成。
     *
     * @param feature       这条用途对应的旁路开关（开关关或旁路模型未配则不调用）
     * @param systemPrompt  系统提示词
     * @param userContent   用户内容
     * @param headerContext 本次调用的会话上下文；占位符缺值的那一条请求头整体省略
     * @return 模型正文；旁路未启用或调用失败时为空
     */
    public Optional<String> chat(BypassFeature feature, String systemPrompt, String userContent,
                                 ModelHeaderTemplates.HeaderContext headerContext) {
        SettingsView settings = settingsProvider.current().orElse(null);
        BypassSettings bypass = settings == null ? BypassSettings.disabled() : settings.bypass();
        if (!bypass.active(feature)) {
            return Optional.empty();
        }
        Long bypassModelId = bypass.modelId();
        try {
            RuntimeModel bypassModel = modelService.bypassRuntimeModel(bypassModelId, settings);
            TextModelConfig config = bypassModel.textConfig().toBuilder()
                    .returnThinking(false)
                    .sendThinking(false)
                    .maxTokens(COMPACT_MAX_TOKENS)
                    .timeout(COMPACT_TIMEOUT)
                    .build();
            ChatResponseEntity response = singleTurnChat.call(config,
                    bypassModel.renderRequestHeaders(headerContext), systemPrompt, userContent);
            AiMessageEntity message = response == null ? null : response.getAiMessageEntity();
            if (message == null || message.text() == null || message.text().isBlank()) {
                log.warn("旁路模型返回空正文: feature={}, bypassModelId={}", feature, bypassModelId);
                return Optional.empty();
            }
            return Optional.of(message.text().strip());
        } catch (Exception error) {
            log.warn("旁路模型调用失败: feature={}, bypassModelId={}, reason={}", feature, bypassModelId,
                    error.getMessage());
            return Optional.empty();
        }
    }
}
