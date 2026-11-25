package com.summit.dp.model.application.vo;

import com.summit.core.conf.ModelRetryConfig;
import com.summit.dp.user_configs.application.vo.SettingsView;

import java.time.Duration;

/**
 * 用户设置里的重试参数到框架请求级配置的唯一翻译点。
 *
 * <p>主对话与子 Agent 委派都从这里取：两处各写一遍，退避口径迟早飘成两套，
 * 而用户看到的只有一个开关。</p>
 */
public final class ModelRetrySettings {

    private ModelRetrySettings() {
    }

    /**
     * 构造请求级重试配置：次数与间隔上限取自设置，{@code settings} 为空时只打开开关、
     * 其余交给框架默认值（3 次 / 10 秒），保持「没有设置行也能跑」。
     *
     * <p>{@code initialDelay} 与 {@code multiplier} 不覆盖：框架的退避是
     * {@code random(0, min(initialDelay * multiplier^n, maxDelay))}，上限一旦给出，
     * 起始值与倍数就只剩噪声作用，多配两个旋钮徒增理解成本。</p>
     */
    public static ModelRetryConfig toRequestConfig(SettingsView settings) {
        if (settings == null) {
            return ModelRetryConfig.builder().enabled(true).build();
        }
        return ModelRetryConfig.builder()
                .enabled(true)
                .maxRetries(settings.modelMaxRetries())
                .maxDelay(Duration.ofMillis(settings.modelMaxRetryDelayMs()))
                .build();
    }
}
