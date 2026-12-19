package com.summit.dp.model.application.command;

import com.summit.core.model.ModelProtocol;
import com.summit.dp.model.domain.model.ModelCapability;

/**
 * 模型配置通用命令：新增(add)与更新(update)共用；更新时依据 id 定位记录。
 *
 * @param providerConfigId 归属的提供商预设；{@code null} 表示不修改，{@code 0} 表示解除归属
 * @param useProvider 是否实时使用提供方密钥；新增归属模型默认开启，更新不传则保留
 * @param baseUrl 完整请求端点；留空表示跟随提供商（按提供商的当前配置解析），未归属时必须填写
 * @param capability 接口用途；与模型名一起决定这一行是不是同一条记录，更新不传则保留
 * @param protocol 线路协议；与提供商无关的独立事实，更新不传则保留
 */
public record ModelConfigCommand (
        Long id,
        String modelName,
        String baseUrl,
        String apiKey,
        Boolean vision,
        Long providerConfigId,
        Boolean useProvider,
        ModelCapability capability,
        ModelProtocol protocol,
        java.util.Map<String, String> headers
){
    public ModelConfigCommand(Long id, String modelName, String baseUrl, String apiKey, Boolean vision,
                              Long providerConfigId, Boolean useProvider, ModelCapability capability,
                              ModelProtocol protocol) {
        this(id, modelName, baseUrl, apiKey, vision, providerConfigId, useProvider, capability, protocol, null);
    }

    public ModelConfigCommand(Long id, String modelName, String baseUrl, String apiKey, Boolean vision,
                              Long providerConfigId, Boolean useProvider) {
        this(id, modelName, baseUrl, apiKey, vision, providerConfigId, useProvider, null, null, null);
    }

    /** 兼容既有调用：不指定提供商归属。 */
    public ModelConfigCommand(Long id, String modelName, String baseUrl, String apiKey, Boolean vision) {
        this(id, modelName, baseUrl, apiKey, vision, null, null, null, null, null);
    }
}
