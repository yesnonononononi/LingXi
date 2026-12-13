package com.summit.dp.model.application.service;

import com.summit.dp.provider.application.vo.ProviderConfigVO;

/**
 * 模型请求端点：跟随提供商时用它的 {@code /v1} 基础地址，覆盖时用模型自己保存的完整端点。
 *
 * <p>提供商只存一份基础地址，操作路径由框架按「协议 + 用途」补；模型行只有在指向代理或自带路径的
 * 网关时才存完整端点。判据只在这里，写入（新建、批量、展示）与运行时解析共用同一个口径。</p>
 */
final class ProviderEndpoints {

    private ProviderEndpoints() {
    }

    /**
     * @param provider 归属的提供商；未归属或没有基础地址时为空
     * @return 跟随状态的端点；{@code null} 表示无从解析
     */
    static String of(ProviderConfigVO provider) {
        if (provider == null || provider.getBaseUrl() == null || provider.getBaseUrl().isBlank()) return null;
        return provider.getBaseUrl().trim();
    }
}
