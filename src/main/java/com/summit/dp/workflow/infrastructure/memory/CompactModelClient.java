package com.summit.dp.workflow.infrastructure.memory;

import com.summit.core.conf.ModelConfig;
import com.summit.core.conversation.api.ChatResponseEntity;
import com.summit.core.conversation.message.AiMessageEntity;
import com.summit.dp.model.application.service.ModelChatGateway;
import com.summit.dp.model.application.service.ModelService;
import com.summit.dp.user_configs.application.service.SettingsProvider;
import com.summit.dp.user_configs.application.vo.SettingsView;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Optional;

/**
 * 旁路记忆模型调用门面：统一读取专用压缩模型并执行无工具的同步文本生成。
 *
 * <p>未配置专用压缩模型时直接返回空，绝不静默回落到主对话模型，避免旁路沉淀与精简消耗主力预算。</p>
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

    /** 当前用户配置是否已开启执行后自动沉淀记忆。 */
    public boolean isAutoDistillEnabled() {
        return settingsProvider.current().map(SettingsView::autoMemoryDistill).orElse(false);
    }

    /** 当前是否已配置可用（且非空）的专用压缩模型标识。 */
    public boolean hasCompactModel() {
        return settingsProvider.current().map(SettingsView::compactModelId).orElse(null) != null;
    }

    /**
     * 使用专用压缩模型执行一次同步文本生成；未配置压缩模型或调用失败时返回空。
     */
    public Optional<String> chat(String systemPrompt, String userContent) {
        SettingsView settings = settingsProvider.current().orElse(null);
        Long compactModelId = settings == null ? null : settings.compactModelId();
        if (compactModelId == null) {
            return Optional.empty();
        }
        try {
            ModelConfig base = modelService.runtimeConfig(compactModelId, settings);
            ModelConfig config = base.toBuilder()
                    .returnThinking(false)
                    .sendThinking(false)
                    .maxTokens(COMPACT_MAX_TOKENS)
                    .timeout(COMPACT_TIMEOUT)
                    .build();
            ChatResponseEntity response = chatGateway.chat(config, systemPrompt, userContent);
            AiMessageEntity message = response == null ? null : response.getAiMessageEntity();
            if (message == null || message.text() == null || message.text().isBlank()) {
                log.warn("旁路压缩模型返回空正文: compactModelId={}", compactModelId);
                return Optional.empty();
            }
            return Optional.of(message.text().strip());
        } catch (Exception error) {
            log.warn("旁路压缩模型调用失败: compactModelId={}, reason={}", compactModelId, error.getMessage());
            return Optional.empty();
        }
    }
}
