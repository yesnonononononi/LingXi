package com.summit.dp.model.domain.model;


import com.summit.dp.shared.exception.ClientException;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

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

    public ModelConfig(Long id, String baseUrl, String apiKey, String modelName, String provider,
                       Long providerConfigId, boolean vision) {
        this(id, baseUrl, apiKey, modelName, provider, providerConfigId, vision, false,
                ModelCapability.ofFrameworkProvider(provider));
    }

    public ModelConfig(Long id, String baseUrl, String apiKey, String modelName, String provider,
                       Long providerConfigId, boolean vision, boolean useProvider) {
        this(id, baseUrl, apiKey, modelName, provider, providerConfigId, vision, useProvider,
                ModelCapability.ofFrameworkProvider(provider));
    }

    /** 兼容既有调用：未归属任何提供商预设。 */
    public ModelConfig(Long id, String baseUrl, String apiKey, String modelName, String provider, boolean vision) {
        this(id, baseUrl, apiKey, modelName, provider, null, vision);
    }

    public void changeModelName(String modelName) {
        throwIf(modelName == null || modelName.isBlank(), "模型名称不能为空");
        this.modelName = modelName.trim();
    }

    public void changeBaseUrl(String baseUrl) {
        throwIf(baseUrl == null || baseUrl.isBlank(), "模型请求地址不能为空");
        this.baseUrl = baseUrl.trim();
    }

    public void changeApiKey(String apiKey) {
        this.apiKey = apiKey;
    }

    public void changeVision(boolean vision) {
        this.vision = vision;
    }

    /** 调用协议显式保存，不能依赖模型名称猜测。 */
    public void changeProvider(String provider) {
        this.provider = provider == null || provider.isBlank() ? null : provider.trim();
    }

    public void changeUseProvider(boolean useProvider) {
        this.useProvider = useProvider;
    }

    /**
     * 用途与框架 provider 名同源：改用途即改 provider，两者不允许分叉。
     *
     * <p>用途为空视为文本模型，与旧数据回填结果一致。</p>
     */
    public void changeCapability(ModelCapability capability) {
        this.capability = capability == null ? ModelCapability.CHAT : capability;
        this.provider = this.capability.frameworkProvider();
    }

    public ModelCapability getCapability() {
        return capability == null ? ModelCapability.CHAT : capability;
    }

    /** {@code 0} 表示显式解除归属（归入「未分组」）；正数指向 provider_config.id。 */
    public void changeProviderConfigId(Long providerConfigId) {
        this.providerConfigId = providerConfigId == null || providerConfigId <= 0 ? null : providerConfigId;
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
