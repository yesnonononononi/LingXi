package com.summit.dp.acp.contract;

import java.util.List;

/**
 * 动态下发的会话配置项，供桌面端与 Orca 渲染下拉选项而无需硬编码。
 */
public record ConfigOption(
        String id,
        String name,
        String category,
        String currentValue,
        List<OptionValue> options
) {
    /** 单个可选配置值。 */
    public record OptionValue(String value, String name, String description) {
    }
}
