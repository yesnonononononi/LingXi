package com.summit.lx.model;

import com.summit.core.conf.CompactModelConfig;
import com.summit.lx.model.infrastructure.config.ChatModelProperties;
import com.summit.lx.model.application.service.ModelServiceImpl;
import com.summit.lx.model.application.vo.RuntimeModel;
import com.summit.lx.model.domain.model.ModelConfig;
import com.summit.lx.model.domain.repo.ModelConfigRepository;
import com.summit.lx.provider.application.service.ProviderConfigService;
import com.summit.lx.user_configs.application.vo.BypassSettings;
import com.summit.lx.user_configs.application.vo.SettingsView;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 专用压缩模型的请求级路由守卫。
 *
 * <p>三个不变量：选中时复用开关**必须**关掉（否则框架根本不会看 compactModel），
 * 未选时**必须**保持复用（否则压缩会去连 yaml 里那套空 base-url），
 * 选中但不可用（被删/缺密钥）时**必须**回落而不是让每一轮对话都失败。</p>
 */
class CompactionModelRoutingTest {

    private static final long CHAT_MODEL_ID = 7L;
    private static final long COMPACT_MODEL_ID = 9L;

    private final ModelConfigRepository repository = mock(ModelConfigRepository.class);
    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withBean(ChatModelProperties.class, ChatModelPropertiesTestSupport::defaults)
            .withBean(ModelConfigRepository.class, () -> repository)
            .withBean(ProviderConfigService.class, () -> mock(ProviderConfigService.class))
            .withBean(ModelServiceImpl.class);

    @BeforeEach
    void setUp() {
        when(repository.findById(CHAT_MODEL_ID)).thenReturn(Optional.of(new ModelConfig(CHAT_MODEL_ID,
                "https://chat.invalid/v1", "chat-key", "chat-model", null, false)));
    }

    @Test
    @DisplayName("选中专用压缩模型：关闭复用，压缩连接换成它自己的")
    void dedicatedCompactModelReplacesChatConnectionForSummaries() {
        when(repository.findById(COMPACT_MODEL_ID)).thenReturn(Optional.of(new ModelConfig(COMPACT_MODEL_ID,
                "https://compact.invalid/v1", "compact-key", "compact-model", null, false)));
        contextRunner.run(context -> {
            RuntimeModel runtime = context.getBean(ModelServiceImpl.class)
                    .resolveRuntimeConfig(CHAT_MODEL_ID, settings(COMPACT_MODEL_ID, "minimal", "high"));
            assertEquals("https://chat.invalid/v1", runtime.textConfig().getBaseUrl());
            assertFalse(runtime.textConfig().isReuseModelForCompaction());
            CompactModelConfig compact = runtime.textConfig().getCompactModel();
            assertNotNull(compact);
            assertEquals("https://compact.invalid/v1", compact.baseUrl());
            assertEquals("compact-key", compact.apiKey());
            assertEquals("compact-model", compact.modelName());
            assertEquals("minimal", compact.reasoningEffort(), "旁路档位优先于全局档位");
        });
    }

    @Test
    @DisplayName("旁路思考强度未设置：摘要沿用全局档位，两者都空就不指定")
    void unsetBypassEffortFallsBackToTheGlobalStrengthAndThenToNothing() {
        when(repository.findById(COMPACT_MODEL_ID)).thenReturn(Optional.of(new ModelConfig(COMPACT_MODEL_ID,
                "https://compact.invalid/v1", "compact-key", "compact-model", null, false)));
        contextRunner.run(context -> {
            ModelServiceImpl service = context.getBean(ModelServiceImpl.class);
            CompactModelConfig inherited = service
                    .resolveRuntimeConfig(CHAT_MODEL_ID, settings(COMPACT_MODEL_ID, null, "high"))
                    .textConfig().getCompactModel();
            assertNotNull(inherited);
            assertEquals("high", inherited.reasoningEffort(), "沿用全局就是把对话链路的档位带进摘要");

            CompactModelConfig unstated = service
                    .resolveRuntimeConfig(CHAT_MODEL_ID, settings(COMPACT_MODEL_ID, null, null))
                    .textConfig().getCompactModel();
            assertNotNull(unstated);
            assertNull(unstated.reasoningEffort(), "两边都没设时交回框架缺省（不指定、不思考）");
        });
    }

    @Test
    @DisplayName("未选专用模型：沿用对话模型做摘要")
    void absentSelectionKeepsReusingTheChatModel() {
        contextRunner.run(context -> {
            RuntimeModel runtime = context.getBean(ModelServiceImpl.class)
                    .resolveRuntimeConfig(CHAT_MODEL_ID, settings(null));
            assertTrue(runtime.textConfig().isReuseModelForCompaction());
            assertNull(runtime.textConfig().getCompactModel());
        });
    }

    @Test
    @DisplayName("选中的模型已被删除：回落到对话模型")
    void danglingSelectionFallsBackToTheChatModel() {
        contextRunner.run(context -> {
            RuntimeModel runtime = context.getBean(ModelServiceImpl.class)
                    .resolveRuntimeConfig(CHAT_MODEL_ID, settings(404L));
            assertTrue(runtime.textConfig().isReuseModelForCompaction());
            assertNull(runtime.textConfig().getCompactModel());
        });
    }

    @Test
    @DisplayName("压缩模型缺密钥：回落，且不把空密钥送进请求")
    void incompleteSelectionFallsBackToTheChatModel() {
        when(repository.findById(COMPACT_MODEL_ID)).thenReturn(Optional.of(new ModelConfig(COMPACT_MODEL_ID,
                "https://compact.invalid/v1", "  ", "compact-model", null, false)));
        contextRunner.run(context -> {
            RuntimeModel runtime = context.getBean(ModelServiceImpl.class)
                    .resolveRuntimeConfig(CHAT_MODEL_ID, settings(COMPACT_MODEL_ID));
            assertTrue(runtime.textConfig().isReuseModelForCompaction());
            assertNull(runtime.textConfig().getCompactModel());
        });
    }

    private static SettingsView settings(Long bypassModelId) {
        return settings(bypassModelId, null, null);
    }

    /** 旁路档位与全局档位都是思考强度的输入：旁路优先，没配沿用全局。 */
    private static SettingsView settings(Long bypassModelId, String bypassEffort, String globalEffort) {
        return SettingsView.builder()
                .modelId(CHAT_MODEL_ID)
                .maxTokens(1234)
                .reasoningEffort(globalEffort)
                .teamSize(10)
                .bypass(new BypassSettings(bypassModelId, bypassEffort, true, false, false, false))
                .build();
    }
}
