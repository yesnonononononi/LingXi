package com.summit.dp.provider.infrastructure.persistence.po;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/** 提供商配置的 JSON 记录类型（{@code providers.json}）；库内的 {@code provider_config} 表已由 V44 退休。 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ProviderConfigPO {
    private Long id;
    private String name;
    private String icon;
    private String baseUrl;
    private String apiKey;
    private Integer sortOrder;
    private java.util.Map<String, String> headers;
    private Instant createTime;
    private Instant updateTime;
}
