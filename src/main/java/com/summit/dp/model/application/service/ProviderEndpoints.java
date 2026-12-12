package com.summit.dp.model.application.service;

import com.summit.core.model.ModelProtocol;
import com.summit.dp.model.domain.model.ModelCapability;
import com.summit.dp.provider.application.vo.ProviderConfigVO;

/**
 * 模型端点解析：跟随提供商时由提供商配置实时推导，覆盖时用模型自己保存的完整端点。
 *
 * <p>提供商记录存 API 基础地址（拉模型列表也用它），模型记录存完整请求地址。对话端点能由
 * 基础地址按协议稳定推导，图片与语音路径因厂商而异，跟随时落基础地址。判据只在这里，写入（新建、
 * 批量）与运行时解析共用同一个口径。</p>
 */
final class ProviderEndpoints {

    private ProviderEndpoints() {
    }

    /**
     * @return 该提供商下这一用途的端点；未归属或提供商没有基础地址时为空
     */
    static String of(ProviderConfigVO provider, ModelCapability capability, ModelProtocol protocol) {
        if (provider == null || provider.getBaseUrl() == null || provider.getBaseUrl().isBlank()) return null;
        if (capability != null && capability != ModelCapability.CHAT) return provider.getBaseUrl().trim();
        return protocol == ModelProtocol.ANTHROPIC ? provider.getMessagesEndpoint() : provider.getChatEndpoint();
    }
}
