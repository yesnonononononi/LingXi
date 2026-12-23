package com.summit.lx.user_configs;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.ddd.application.vo.Result;
import com.summit.lx.model.application.service.ModelService;
import com.summit.lx.model.application.vo.ModelConfigVO;
import com.summit.lx.model.domain.model.ModelCapability;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.user_configs.api.request.UserConfigRequest;
import com.summit.lx.user_configs.application.command.UserConfigCommand;
import com.summit.lx.user_configs.application.service.DefaultSettingsProvider;
import com.summit.lx.user_configs.application.service.impl.UserConfigServiceImpl;
import com.summit.lx.user_configs.domain.model.UserConfig;
import com.summit.lx.user_configs.domain.repository.UserConfigRepository;
import com.summit.lx.user_configs.infrastructure.fs.SettingsDirectoryMigrator;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 语音模型两路（朗读 / 语音输入）的选择三态与模型用途校验。 */
class UserConfigSpeechModelTest {

    private static ModelConfigVO modelOf(ModelCapability capability, boolean credentialConfigured) {
        return ModelConfigVO.builder().capability(capability).credentialConfigured(credentialConfigured).build();
    }

    @Test
    void bothSelectionsReachTheSettingsProjectionAndClearOnExplicitNull() {
        UserConfig config = UserConfig.defaultConfig();
        UserConfigRepository repository = mock(UserConfigRepository.class);
        when(repository.findSingleton()).thenReturn(Optional.of(config));
        ModelService models = mock(ModelService.class);
        when(models.findById(21L)).thenReturn(Result.success(modelOf(ModelCapability.AUDIO_SPEECH, true)));
        when(models.findById(22L)).thenReturn(Result.success(modelOf(ModelCapability.AUDIO_TRANSCRIPTION, true)));
        DefaultSettingsProvider provider = new DefaultSettingsProvider(repository, "", 10);
        UserConfigServiceImpl service = new UserConfigServiceImpl(repository, models, provider,
                mock(SettingsDirectoryMigrator.class));

        service.update(UserConfigCommand.builder()
                .speechModelId(21L).speechModelIdPresent(true)
                .transcriptionModelId(22L).transcriptionModelIdPresent(true)
                .build());

        assertEquals(21L, provider.current().orElseThrow().speechModelId());
        assertEquals(22L, provider.current().orElseThrow().transcriptionModelId());

        service.update(UserConfigCommand.builder().speechModelIdPresent(true).build());
        assertNull(config.getSpeechModelId());
        assertEquals(22L, config.getTranscriptionModelId());
    }

    @Test
    void textModelsAndMissingCredentialsAreRejected() {
        UserConfig config = UserConfig.defaultConfig();
        UserConfigRepository repository = mock(UserConfigRepository.class);
        when(repository.findSingleton()).thenReturn(Optional.of(config));
        ModelService models = mock(ModelService.class);
        UserConfigServiceImpl service = new UserConfigServiceImpl(repository, models,
                new DefaultSettingsProvider(repository, "", 10), mock(SettingsDirectoryMigrator.class));

        when(models.findById(9L)).thenReturn(Result.success(modelOf(ModelCapability.CHAT, true)));
        assertThrows(ClientException.class, () -> service.update(UserConfigCommand.builder()
                .speechModelId(9L).speechModelIdPresent(true).build()));
        assertThrows(ClientException.class, () -> service.update(UserConfigCommand.builder()
                .transcriptionModelId(9L).transcriptionModelIdPresent(true).build()));

        // 朗读与转写各收各的用途：拿合成行去做语音输入同样被拦下
        when(models.findById(9L)).thenReturn(Result.success(modelOf(ModelCapability.AUDIO_SPEECH, true)));
        assertThrows(ClientException.class, () -> service.update(UserConfigCommand.builder()
                .transcriptionModelId(9L).transcriptionModelIdPresent(true).build()));

        when(models.findById(9L)).thenReturn(Result.success(modelOf(ModelCapability.AUDIO_SPEECH, false)));
        assertThrows(ClientException.class, () -> service.update(UserConfigCommand.builder()
                .speechModelId(9L).speechModelIdPresent(true).build()));
        verify(repository, never()).updateById(any());
    }

    @Test
    void requestDistinguishesMissingFromExplicitNull() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        UserConfigRequest absent = mapper.readValue("{}", UserConfigRequest.class);
        assertFalse(absent.isSpeechModelIdPresent());
        assertFalse(absent.isTranscriptionModelIdPresent());

        UserConfigRequest cleared = mapper.readValue(
                "{\"speechModelId\":null,\"transcriptionModelId\":null}", UserConfigRequest.class);
        assertTrue(cleared.isSpeechModelIdPresent());
        assertTrue(cleared.isTranscriptionModelIdPresent());
        assertNull(cleared.getSpeechModelId());
        assertNull(cleared.getTranscriptionModelId());
    }
}
