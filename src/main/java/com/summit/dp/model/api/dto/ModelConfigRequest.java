package com.summit.dp.model.api.dto;

import com.fasterxml.jackson.annotation.JsonAlias;

public record ModelConfigRequest(
        Long id,
        String modelName,
        String baseUrl,
        String apiKey,
        /** 接口用途：CHAT / IMAGE / AUDIO_SPEECH / AUDIO_TRANSCRIPTION，空表示不指定。 */
        String capability,
        Boolean vision,
        Long providerConfigId,
        @JsonAlias("useProviderApiKey") Boolean useProvider
) {
}
