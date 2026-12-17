package com.summit.dp.model.api.dto;

import com.fasterxml.jackson.annotation.JsonAlias;

public record ModelConfigRequest(
        Long id,
        String modelName,
        String baseUrl,
        String apiKey,
        /** 接口用途：CHAT / IMAGE / AUDIO_SPEECH / AUDIO_TRANSCRIPTION，空表示不指定。 */
        String capability,
        /** 线路协议：OPENAI / ANTHROPIC，空表示 OpenAI 兼容。 */
        String protocol,
        Boolean vision,
        Long providerConfigId,
        @JsonAlias("useProviderApiKey") Boolean useProvider,
        /** 思考档位（off/low/medium/high/xhigh/max）：空串=跟随全局设置，null=不修改。 */
        String reasoningEffort
) {
}
