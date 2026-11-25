package com.summit.dp.user_configs;

import com.summit.core.conf.ModelRetryConfig;
import com.summit.dp.model.application.vo.ModelRetrySettings;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.user_configs.application.service.DefaultSettingsProvider;
import com.summit.dp.user_configs.domain.model.UserConfig;
import com.summit.dp.user_configs.domain.repository.UserConfigRepository;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 模型调用重试策略：默认值、跨层投影与越界校验。 */
class UserConfigModelRetryTest {

    @Test
    void defaultsMatchFrameworkRetryConfig() {
        // 未设置必须归一到框架默认（3 次 / 10 秒），否则升级后行为漂移。
        assertEquals(3, UserConfig.builder().build().resolveModelMaxRetries());
        assertEquals(10000, UserConfig.builder().build().resolveModelMaxRetryDelayMs());
        assertEquals(3, UserConfig.defaultConfig().resolveModelMaxRetries());
        assertEquals(10000, UserConfig.defaultConfig().resolveModelMaxRetryDelayMs());
    }

    @Test
    void configuredValuesReachRequestConfigThroughSettingsView() {
        UserConfig config = UserConfig.defaultConfig();
        config.changeModelMaxRetries(5);
        config.changeModelMaxRetryDelayMs(2000);
        UserConfigRepository repository = mock(UserConfigRepository.class);
        when(repository.findSingleton()).thenReturn(Optional.of(config));

        ModelRetryConfig retry = ModelRetrySettings.toRequestConfig(
                new DefaultSettingsProvider(repository, "", 10).current().orElseThrow());

        // 开关恒开：要不要重试由次数表达（0 = 不重试），不再多一个布尔真源。
        assertTrue(retry.isEnabled());
        assertEquals(5, retry.getMaxRetries());
        assertEquals(Duration.ofMillis(2000), retry.getMaxDelay());
    }

    @Test
    void missingSettingsKeepFrameworkDefaults() {
        ModelRetryConfig retry = ModelRetrySettings.toRequestConfig(null);

        assertTrue(retry.isEnabled());
        assertEquals(3, retry.getMaxRetries());
        assertEquals(Duration.ofSeconds(10), retry.getMaxDelay());
    }

    @Test
    void outOfRangeValuesAreRejectedInsteadOfClamped() {
        UserConfig config = UserConfig.defaultConfig();

        assertThrows(ClientException.class, () -> config.changeModelMaxRetries(-1));
        assertThrows(ClientException.class, () -> config.changeModelMaxRetries(11));
        assertThrows(ClientException.class, () -> config.changeModelMaxRetryDelayMs(99));
        assertThrows(ClientException.class, () -> config.changeModelMaxRetryDelayMs(60_001));
        // 合法边界：0 次（不重试）与 60 秒都要能落。
        config.changeModelMaxRetries(0);
        config.changeModelMaxRetryDelayMs(60_000);
        assertEquals(0, config.resolveModelMaxRetries());
        assertEquals(60_000, config.resolveModelMaxRetryDelayMs());
    }
}
