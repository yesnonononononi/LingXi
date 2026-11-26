package com.summit.dp.user_configs;

import com.summit.ddd.application.vo.Result;
import com.summit.dp.model.application.service.ModelService;
import com.summit.dp.model.application.vo.ModelConfigVO;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.user_configs.application.command.UserConfigCommand;
import com.summit.dp.user_configs.application.service.DefaultSettingsProvider;
import com.summit.dp.user_configs.application.service.impl.UserConfigServiceImpl;
import com.summit.dp.user_configs.domain.model.UserConfig;
import com.summit.dp.user_configs.domain.repository.UserConfigRepository;
import com.summit.dp.user_configs.infrastructure.fs.SettingsDirectoryMigrator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class UserConfigAutoMemoryDistillTest {

    private static final long COMPACT_MODEL_ID = 9L;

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
    @DisplayName("未配置专用压缩模型时开启自动记忆沉淀直接拒绝落库")
    void enablingWithoutCompactModelIsRejected() {
        assertThrows(ClientException.class, () -> service.update(command(true, null, false)));
        verify(repository, never()).updateById(any());
        assertFalse(config.resolveAutoMemoryDistill());
    }

    @Test
    @DisplayName("已配置可用压缩模型时允许开启自动沉淀并同步投影到 SettingsView")
    void enablingWithValidCompactModelPersistsAndProjects() {
        config.changeCompactModel(COMPACT_MODEL_ID);
        when(modelService.findById(COMPACT_MODEL_ID))
                .thenReturn(Result.success(ModelConfigVO.builder().credentialConfigured(true).build()));

        service.update(command(true, null, false));

        assertTrue(config.resolveAutoMemoryDistill());
        assertTrue(service.current().getData().getAutoMemoryDistill());
        assertTrue(settingsProvider.current().orElseThrow().autoMemoryDistill());
        verify(repository).updateById(config);
    }

    @Test
    @DisplayName("同一次请求同时传入有效压缩模型与开启开关允许通过")
    void enablingInSameRequestWithValidCompactModelSucceeds() {
        when(modelService.findById(COMPACT_MODEL_ID))
                .thenReturn(Result.success(ModelConfigVO.builder().credentialConfigured(true).build()));

        service.update(command(true, COMPACT_MODEL_ID, true));

        assertEquals(COMPACT_MODEL_ID, config.getCompactModelId());
        assertTrue(config.resolveAutoMemoryDistill());
    }

    private static UserConfigCommand command(Boolean autoMemoryDistill, Long compactModelId, boolean compactPresent) {
        return new UserConfigCommand(null, null, null, null, null, false, null, null, null, null,
                null, null, null, compactModelId, compactPresent, null, false, null, false, null, false,
                null, null, false, null, false, null, null, null, autoMemoryDistill);
    }
}
