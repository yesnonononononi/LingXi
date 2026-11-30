package com.summit.dp.tools.application.vo;

import lombok.Builder;

@Builder
public record ToolVO(
        String name,
        String description,
        boolean readOnly,
        /** 配置分组，由 {@code ToolCatalog#categoryOf} 唯一判定 */
        ToolCategory category
) {
}
