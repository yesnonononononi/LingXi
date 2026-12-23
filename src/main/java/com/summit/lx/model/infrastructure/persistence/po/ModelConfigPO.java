package com.summit.lx.model.infrastructure.persistence.po;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.summit.lx.model.domain.model.ModelCapability;
import com.summit.core.model.ModelProtocol;

import java.time.Instant;

/**
 * 模型配置的 JSON 记录类型（{@code models.json}）；库内的 {@code model_config} 表已由 V44 退休。
 *
 * <p>已下线的字段（如模型自带的 {@code reasoningEffort}）仍可能留在老用户的
 * {@code models.json} 里，反序列化时直接忽略，不因一个多余键让整个文件读不出来。</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class ModelConfigPO {
    private Long id;
    private String baseUrl;
    private String apiKey;
    private String modelName;
    private String provider;
    /** 所属提供商预设(provider_config.id)；空=未归属，聚合时归入「未分组」。 */
    private Long providerConfigId;
    private boolean vision;
    private boolean useProvider;
    /** 这一行为哪种请求服务；旧记录缺省时按 provider 回填。 */
    private ModelCapability capability;
    /** 线路协议；空表示 OpenAI 兼容。 */
    private ModelProtocol protocol;
    /** 模型级自定义请求头覆盖。 */
    private java.util.Map<String, String> headers;
    private Instant createTime;
    private Instant updateTime;
}
