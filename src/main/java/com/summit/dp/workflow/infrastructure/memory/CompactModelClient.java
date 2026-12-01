package com.summit.dp.workflow.infrastructure.memory;

import com.summit.core.conf.ModelConfig;
import com.summit.core.conversation.api.ChatResponseEntity;
import com.summit.core.conversation.message.AiMessageEntity;
import com.summit.dp.model.application.service.ModelChatGateway;
import com.summit.dp.model.application.service.ModelService;
import com.summit.dp.user_configs.application.service.SettingsProvider;
import com.summit.dp.user_configs.application.vo.BypassSettings;
import com.summit.dp.user_configs.application.vo.SettingsView;
import com.summit.dp.user_configs.domain.model.BypassFeature;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Optional;

/**
 * 旁路记忆模型调用门面：统一读取旁路模型并执行无工具的同步文本生成。
 *
 * <p>判据只有 {@link BypassSettings#active}：开关开着但旁路模型没配时直接跳过，
 * 绝不静默回落到主对话模型 —— 回落会让「廉价旁路」变成悄悄消耗主力预算。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CompactModelClient {

    private static final int COMPACT_MAX_TOKENS = 4096;
    private static final Duration COMPACT_TIMEOUT = Duration.ofSeconds(60);

    private final SettingsProvider settingsProvider;
    private final ModelService modelService;
    private final ModelChatGateway chatGateway;

    /** 该旁路功能此刻是否真的会发起调用：开关开着且旁路模型已配置。 */
    public boolean isActive(BypassFeature feature) {
        return settingsProvider.current().map(settings -> settings.bypass().active(feature)).orElse(false);
    }

    /**
     * 使用旁路模型执行一次同步文本生成（记忆沉淀与精简共用的旁路用途）。
     *
     * @return 模型正文；旁路未启用或调用失败时为空
     */
    public Optional<String> chat(String systemPrompt, String userContent) {
        SettingsView settings = settingsProvider.current().orElse(null);
        BypassSettings bypass = settings == null ? BypassSettings.disabled() : settings.bypass();
        if (!bypass.active(BypassFeature.MEMORY_DISTILL)) {
            return Optional.empty();
        }
        Long bypassModelId = bypass.modelId();
        try {
            ModelConfig base = modelService.runtimeConfig(bypassModelId, settings);
            ModelConfig config = base.toBuilder()
                    .returnThinking(false)
                    .sendThinking(false)
                    .maxTokens(COMPACT_MAX_TOKENS)
                    .timeout(COMPACT_TIMEOUT)
                    .build();
            ChatResponseEntity response = chatGateway.chat(config, systemPrompt, userContent);
            AiMessageEntity message = response == null ? null : response.getAiMessageEntity();
            if (message == null || message.text() == null || message.text().isBlank()) {
                log.warn("旁路模型返回空正文: bypassModelId={}", bypassModelId);
                return Optional.empty();
            }
            return Optional.of(message.text().strip());
        } catch (Exception error) {
            log.warn("旁路模型调用失败: bypassModelId={}, reason={}", bypassModelId, error.getMessage());
            return Optional.empty();
        }
    }
}
