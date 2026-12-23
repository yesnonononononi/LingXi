package com.summit.lx.model.application.vo;

import lombok.Builder;
import lombok.Data;

import com.summit.lx.model.domain.model.ModelCapability;

@Builder
@Data
public class ModelConfigVO {
    Long id;
    /** 实际请求地址：跟随提供商时为按当前配置解析出的结果。 */
    private String baseUrl;
    /** 端点是否跟随提供商（模型未保存副本）。 */
    private boolean followProviderEndpoint;
    private String apiKey;
    private String modelName;
    private String provider;
    /** 线路协议：决定框架用哪套实现发这次请求。 */
    private com.summit.core.model.ModelProtocol protocol;
    /** 所属提供商预设 ID；空=未分组 */
    private Long providerConfigId;
    /** 聚合自 provider_config 的展示名/图标，列表与下拉按它分组 */
    private String providerName;
    private String providerIcon;
    private boolean vision;
    private boolean useProvider;
    /** 接口用途：文本 / 生图 / 语音合成 / 语音转写。 */
    private ModelCapability capability;
    /** 当前选定的密钥来源是否已配置。 */
    private boolean credentialConfigured;
    /** 脱敏后的模型级自定义请求头覆盖。 */
    private java.util.Map<String, String> headers;
}
