package com.summit.lx.user_configs;

import com.summit.ddd.application.vo.Result;
import com.summit.lx.model.application.service.ModelService;
import com.summit.lx.model.application.vo.ModelConfigVO;
import com.summit.lx.model.domain.model.ModelCapability;
import com.summit.lx.shared.exception.ClientException;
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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * 旁路模型设置的落库守护。
 *
 * <p>钉四件事：显式 null 等于「取消旁路模型」（与「没传」不同）、没传就不许覆盖原值、
 * 凭据不齐或选了图片模型不许落库、开关与模型配置互相独立 ——
 * 开关开着但模型没配时不拦截保存，只是运行时该功能不 active。</p>
 */
class UserConfigBypassModelTest {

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
    @DisplayName("选中旁路模型：落库并回显")
    void bypassModelIsPersisted() {
        when(modelService.findById(BYPASS_MODEL_ID)).thenReturn(Result.success(textModel(true)));

        service.update(command(BYPASS_MODEL_ID, true, null));

        assertEquals(BYPASS_MODEL_ID, config.getBypassModelId());
        assertEquals(BYPASS_MODEL_ID, service.current().getData().getBypassModelId());
        verify(repository).updateById(config);
    }

    @Test
    @DisplayName("显式传 null：取消旁路模型（而不是保持原值）")
    void explicitNullClearsTheBypassModel() {
        config.changeBypassModel(BYPASS_MODEL_ID);

        service.update(command(null, true, null));

        assertNull(config.getBypassModelId());
        verify(repository).updateById(config);
    }

    @Test
    @DisplayName("请求里没带这个字段：保持原值")
    void omittedFieldKeepsTheStoredValue() {
        config.changeBypassModel(BYPASS_MODEL_ID);

        service.update(command(null, false, null));

        assertEquals(BYPASS_MODEL_ID, config.getBypassModelId());
    }

    @Test
    @DisplayName("旁路模型缺凭据：拒绝落库")
    void modelWithoutCredentialIsRejected() {
        when(modelService.findById(BYPASS_MODEL_ID)).thenReturn(Result.success(textModel(false)));

        assertThrows(ClientException.class, () -> service.update(command(BYPASS_MODEL_ID, true, null)));

        verify(repository, never()).updateById(any());
        assertNull(config.getBypassModelId());
    }

    @Test
    @DisplayName("旁路模型选了图片模型：拒绝落库")
    void imageModelIsRejected() {
        when(modelService.findById(BYPASS_MODEL_ID)).thenReturn(Result.success(
                ModelConfigVO.builder().credentialConfigured(true).capability(ModelCapability.IMAGE).build()));

        assertThrows(ClientException.class, () -> service.update(command(BYPASS_MODEL_ID, true, null)));

        assertNull(config.getBypassModelId());
    }

    @Test
    @DisplayName("开关先于模型落库：不拦截，但运行时该功能不 active")
    void switchWithoutModelIsPersistedButNotActive() {
        service.update(command(null, false, true));

        // 开关与模型解耦：开关状态照常保存，前端据此给出「模型未配置」警告。
        Boolean saved = service.current().getData().getBypassPrediction();
        assertTrue(saved);
        assertNull(config.getBypassModelId());
        // 运行时判据：开关开着但模型没配 ⇒ 不发起任何旁路调用。
        assertFalse(settingsProvider.current().orElseThrow().bypass().active(BypassFeature.PREDICTION));
    }

    @Test
    @DisplayName("补配旁路模型后，已开启的开关立即生效")
    void switchBecomesActiveOnceModelIsConfigured() {
        service.update(command(null, false, true));
        when(modelService.findById(BYPASS_MODEL_ID)).thenReturn(Result.success(textModel(true)));

        service.update(command(BYPASS_MODEL_ID, true, null));

        assertTrue(settingsProvider.current().orElseThrow().bypass().active(BypassFeature.PREDICTION));
    }

    private static ModelConfigVO textModel(boolean credentialConfigured) {
        return ModelConfigVO.builder().credentialConfigured(credentialConfigured).capability(ModelCapability.CHAT).build();
    }

    /** 只构造本用例关心的三项：旁路模型 + present 标记 + 指令预测开关。 */
    private static UserConfigCommand command(Long bypassModelId, boolean present, Boolean prediction) {
        return UserConfigCommand.builder()
                .bypassModelId(bypassModelId)
                .bypassModelIdPresent(present)
                .bypassPrediction(prediction)
                .build();
    }
}
