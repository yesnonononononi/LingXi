package com.summit.lx.user_configs;

import com.summit.ddd.application.vo.Result;
import com.summit.lx.model.application.service.ModelService;
import com.summit.lx.model.application.vo.ModelConfigVO;
import com.summit.lx.model.domain.model.ModelCapability;
import com.summit.lx.user_configs.application.command.UserConfigCommand;
import com.summit.lx.user_configs.application.service.DefaultSettingsProvider;
import com.summit.lx.user_configs.application.service.impl.UserConfigServiceImpl;
import com.summit.lx.user_configs.domain.model.BypassFeature;
import com.summit.lx.user_configs.domain.model.UserConfig;
import com.summit.lx.user_configs.domain.repository.UserConfigRepository;
import com.summit.lx.user_configs.infrastructure.fs.SettingsDirectoryMigrator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 记忆沉淀开关的落库与生效判据。
 *
 * <p>开关与模型配置解耦：先开开关不拦截保存，但旁路模型没配时运行时不 active ——
 * 「配置未完成」由前端给警告，而不是把用户的保存拦在门外。</p>
 */
class UserConfigAutoMemoryDistillTest {

    private static final long BYPASS_MODEL_ID = 9L;

    private UserConfigRepository repository;
    private ModelService modelService;
    private DefaultSettingsProvider settingsProvider;
    private UserConfigServiceImpl service;
    private UserConfig config;

    @BeforeEach
    void setUp() {
        config = UserConfig.defaultConfig();
        repository = mock(UserConfigRepository.class);
        when(repository.findSingleton()).thenReturn(Optional.of(config));
        modelService = mock(ModelService.class);
        settingsProvider = new DefaultSettingsProvider(repository, "", 10);
        service = new UserConfigServiceImpl(repository, modelService, settingsProvider,
                mock(SettingsDirectoryMigrator.class));
        ReflectionTestUtils.setField(service, "activeDataDir", "/data/current");
    }

    @Test
    @DisplayName("未配旁路模型时开启自动沉淀：照常落库，但不 active")
    void enablingWithoutBypassModelPersistsButIsNotActive() {
        service.update(command(true, null, false));

        assertTrue(config.resolveBypassEnabled(BypassFeature.MEMORY_DISTILL));
        assertTrue(service.current().getData().getAutoMemoryDistill());
        assertFalse(settingsProvider.current().orElseThrow().bypass().active(BypassFeature.MEMORY_DISTILL));
        verify(repository).updateById(config);
    }

    @Test
    @DisplayName("同一次请求里带上可用的旁路模型并开启开关：立即 active")
    void enablingWithBypassModelInSameRequestIsActive() {
        when(modelService.findById(BYPASS_MODEL_ID))
                .thenReturn(Result.success(ModelConfigVO.builder()
                        .credentialConfigured(true)
                        .capability(ModelCapability.CHAT)
                        .build()));

        service.update(command(true, BYPASS_MODEL_ID, true));

        assertEquals(BYPASS_MODEL_ID, config.getBypassModelId());
        assertTrue(config.resolveBypassEnabled(BypassFeature.MEMORY_DISTILL));
        assertTrue(settingsProvider.current().orElseThrow().bypass().active(BypassFeature.MEMORY_DISTILL));
    }

    private static UserConfigCommand command(Boolean autoMemoryDistill, Long bypassModelId, boolean bypassPresent) {
        return UserConfigCommand.builder()
                .autoMemoryDistill(autoMemoryDistill)
                .bypassModelId(bypassModelId)
                .bypassModelIdPresent(bypassPresent)
                .build();
    }
}
