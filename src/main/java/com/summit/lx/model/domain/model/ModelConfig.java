package com.summit.lx.model.domain.model;


import com.summit.core.model.ModelProtocol;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.model.ModelHeaderTemplates;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.Map;

@AllArgsConstructor
@Getter
@NoArgsConstructor
public class ModelConfig {
    public static final int MODEL_NAME_MAX_LENGTH = 100;
    private Long id;
    private String baseUrl;
    private String apiKey;
    private String modelName;
    private String provider;
    /** 提供方删除后仍保留原标识，避免静默改变密钥来源。 */
    private Long providerConfigId;
    private boolean vision;
    private boolean useProvider;
    /** 这一行为哪种请求服务；与模型名一起构成模型行的身份。 */
    private ModelCapability capability;
    /** 线路协议：决定框架用哪套实现发这次请求，空表示 OpenAI 兼容。 */
    private ModelProtocol protocol;
    /** 模型级自定义请求头覆盖（按 Key 覆盖提供商默认头，空串表示屏蔽继承的同名头）。 */
    private Map<String, String> headers;

    public ModelConfig(Long id, String baseUrl, String apiKey, String modelName, String provider,
                       Long providerConfigId, boolean vision, boolean useProvider,
                       ModelCapability capability, ModelProtocol protocol) {
        this(id, baseUrl, apiKey, modelName, provider, providerConfigId, vision, useProvider,
                capability, protocol, Map.of());
    }

    public ModelConfig(Long id, String baseUrl, String apiKey, String modelName, String provider,
                       Long providerConfigId, boolean vision) {
        this(id, baseUrl, apiKey, modelName, provider, providerConfigId, vision, false,
                ModelCapability.ofLegacyProvider(provider), null);
    }

    public ModelConfig(Long id, String baseUrl, String apiKey, String modelName, String provider,
                       Long providerConfigId, boolean vision, boolean useProvider) {
        this(id, baseUrl, apiKey, modelName, provider, providerConfigId, vision, useProvider,
                ModelCapability.ofLegacyProvider(provider), null);
    }

    /** 兼容既有调用：未归属任何提供商预设。 */
    public ModelConfig(Long id, String baseUrl, String apiKey, String modelName, String provider, boolean vision) {
        this(id, baseUrl, apiKey, modelName, provider, null, vision);
    }

    public void changeModelName(String modelName) {
        throwIf(modelName == null || modelName.isBlank(), "模型名称不能为空");
        this.modelName = modelName.trim();
    }

    /**
     * 请求地址。留空表示跟随提供商：端点由提供商的当前配置实时解析，模型上不保存副本。
     *
     * <p>只有用户显式覆盖（代理、自带路径的网关）时才落值，此时提供商改地址不影响这条模型。</p>
     */
    public void changeBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl == null || baseUrl.isBlank() ? null : baseUrl.trim();
    }

    /** 端点是否跟随提供商实时解析：模型未保存副本且归属了提供商。 */
    public boolean isFollowingProviderEndpoint() {
        return (baseUrl == null || baseUrl.isBlank()) && providerConfigId != null;
    }

    public void changeApiKey(String apiKey) {
        this.apiKey = apiKey;
    }

    public void changeVision(boolean vision) {
        this.vision = vision;
    }

    public void changeUseProvider(boolean useProvider) {
        this.useProvider = useProvider;
    }

    /**
     * 用途只描述这一行为哪种请求服务，不再牵连协议：生图与语音走 OpenAI 兼容线路，
     * 对话则可能两种协议都支持，由 {@link #changeProtocol} 单独声明。
     */
    public void changeCapability(ModelCapability capability) {
        this.capability = capability == null ? ModelCapability.CHAT : capability;
    }

    /** 线路协议显式保存，不从模型名称猜。 */
    public void changeProtocol(ModelProtocol protocol) {
        this.protocol = protocol;
    }

    /** 未声明时按 OpenAI 兼容处理：历史上除 Anthropic 之外的端点都是这一套。 */
    public ModelProtocol getProtocol() {
        return protocol == null ? ModelProtocol.OPENAI : protocol;
    }

    public ModelCapability getCapability() {
        return capability == null ? ModelCapability.CHAT : capability;
    }

    public void changeHeaders(Map<String, String> headers) {
        this.headers = ModelHeaderTemplates.normalizeForStorage(headers, true);
    }

    public Map<String, String> getHeaders() {
        return headers == null ? Map.of() : headers;
    }

    /** {@code 0} 表示显式解除归属（归入「未分组」）；正数指向 provider_config.id。 */
    public void changeProviderConfigId(Long providerConfigId) {
        this.providerConfigId = providerConfigId == null || providerConfigId <= 0 ? null : providerConfigId;
    }

    /**
     * 判重身份：同一提供商下「模型名 + 用途」相同即同一条模型行。
     *
     * <p>同名模型的朗读行与对话行共存是常态，所以用途必须进身份；提供商进身份是因为
     * 不同提供商下的同名模型互不相干。
     */
    public String identityKey() {
        return providerConfigId + "\u0000" + modelName + "\u0000" + getCapability();
    }

    public String getMaskedApiKey() {
        if (apiKey == null || apiKey.isEmpty()) return apiKey;
        int length = apiKey.codePointCount(0, apiKey.length());
        int visible = length / 5;
        int prefixEnd = apiKey.offsetByCodePoints(0, visible);
        int suffixStart = apiKey.offsetByCodePoints(0, length - visible);
        return apiKey.substring(0, prefixEnd) + "***" + apiKey.substring(suffixStart);
    }
    private void throwIf(boolean condition, String err) {
        if (condition) throw new ClientException(err);
    }

}
