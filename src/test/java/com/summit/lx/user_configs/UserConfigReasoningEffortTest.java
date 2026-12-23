package com.summit.lx.user_configs;

import com.summit.lx.model.application.service.ModelService;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.user_configs.application.command.UserConfigCommand;
import com.summit.lx.user_configs.application.service.DefaultSettingsProvider;
import com.summit.lx.user_configs.application.service.impl.UserConfigServiceImpl;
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
 * 思考强度入参的校验口径：命中框架预设即预设强度，其余合法单词是自定义强度。
 *
 * <p>形态不合法（含空白/控制字符或超长）必须是中文业务提示，且**一个字段都不许落库**
 * （半截保存比报错更难查）。</p>
 */
class UserConfigReasoningEffortTest {

    private UserConfigRepository repository;
    private UserConfigServiceImpl service;
    private UserConfig config;

    @BeforeEach
    void setUp() {
        config = UserConfig.defaultConfig();
        repository = mock(UserConfigRepository.class);
        when(repository.findSingleton()).thenReturn(Optional.of(config));
        service = new UserConfigServiceImpl(repository, mock(ModelService.class),
                new DefaultSettingsProvider(repository, "", 10), mock(SettingsDirectoryMigrator.class));
        ReflectionTestUtils.setField(service, "activeDataDir", "/data/current");
    }

    @Test
    @DisplayName("形态不合法的值：中文业务提示，且不落库")
    void malformedEffortFailsWithBusinessMessage() {
        ClientException error = assertThrows(ClientException.class,
                () -> service.update(command("two words")));

        assertTrue(error.getMessage().contains("思考强度"), "提示必须说清是哪个字段: " + error.getMessage());
        assertTrue(error.getMessage().contains("two words"), "提示必须带上收到的值: " + error.getMessage());
        assertEquals("low", config.getReasoningEffort(), "校验失败不许改动已存值");
        verify(repository, never()).updateById(config);
    }

    @Test
    @DisplayName("预设照常落库")
    void presetEffortIsPersisted() {
        service.update(command("xhigh"));

        assertEquals("xhigh", config.getReasoningEffort());
        verify(repository).updateById(config);
    }

    @Test
    @DisplayName("自定义强度原样落库：预设不是入参白名单")
    void customEffortIsPersisted() {
        service.update(command("ultra"));

        assertEquals("ultra", config.getReasoningEffort());
        verify(repository).updateById(config);
    }

    @Test
    @DisplayName("未传档位不改动原值")
    void absentEffortKeepsStoredValue() {
        service.update(command(null));

        assertEquals("low", config.getReasoningEffort(), "默认值就是框架预设 low");
    }

    private static UserConfigCommand command(String reasoningEffort) {
        return UserConfigCommand.builder().reasoningEffort(reasoningEffort).build();
    }
}
