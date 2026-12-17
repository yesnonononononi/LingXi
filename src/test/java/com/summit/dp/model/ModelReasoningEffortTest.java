package com.summit.dp.model;

import com.summit.dp.model.Infrastructure.repo.ModelConfigRepositoryImpl;
import com.summit.dp.model.application.command.ModelConfigCommand;
import com.summit.dp.model.application.service.ModelServiceImpl;
import com.summit.dp.model.domain.model.ModelConfig;
import com.summit.dp.model.domain.repo.ModelConfigRepository;
import com.summit.dp.provider.application.service.ProviderConfigService;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.user_configs.application.vo.SettingsView;
import com.summit.dp.user_configs.domain.model.ReasoningEffort;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import java.nio.file.Path;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 模型自带思考档位与全局思考强度的覆盖关系，以及三态写入与落盘往返。 */
class ModelReasoningEffortTest {
    @TempDir
    Path directory;

    private final ModelConfigRepository repository = mock(ModelConfigRepository.class);
    private final ModelServiceImpl service = new ModelServiceImpl(repository, mock(ProviderConfigService.class),
            ChatModelPropertiesTestSupport.defaults());

    @Test
    void modelLevelEffortOverridesTheGlobalSetting() {
        ModelConfig model = model(1L);
        model.changeReasoningEffort(ReasoningEffort.HIGH);
        when(repository.findById(1L)).thenReturn(Optional.of(model));
        SettingsView global = SettingsView.builder().maxTokens(4096).reasoningEffort("low").teamSize(10).build();

        assertEquals("high", service.runtimeConfig(1L, global).getReasoningEffort());
        assertEquals(4096, service.runtimeConfig(1L, global).getMaxTokens(), "覆盖档位不能顺带动其它全局项");
    }

    @Test
    void withoutModelLevelEffortTheGlobalSettingStillApplies() {
        when(repository.findById(1L)).thenReturn(Optional.of(model(1L)));
        SettingsView global = SettingsView.builder().reasoningEffort("off").teamSize(10).build();

        assertEquals("off", service.runtimeConfig(1L, global).getReasoningEffort());
    }

    @Test
    void addStoresEffortAndUpdateKeepsClearsOrRejectsIt() {
        service.add(new ModelConfigCommand(null, "model", "https://example.invalid", "key", false, null, null,
                null, null, "medium"));
        ArgumentCaptor<ModelConfig> saved = ArgumentCaptor.forClass(ModelConfig.class);
        verify(repository).save(saved.capture());
        assertEquals(ReasoningEffort.MEDIUM, saved.getValue().getReasoningEffort());

        ModelConfig existing = model(1L);
        existing.changeReasoningEffort(ReasoningEffort.HIGH);
        when(repository.findById(1L)).thenReturn(Optional.of(existing));

        service.update(new ModelConfigCommand(1L, null, null, null, null, null, null, null, null, "off"));
        assertEquals(ReasoningEffort.OFF, existing.getReasoningEffort());

        // 不传即保持原值：别把「没提交这个字段」当成清除。
        service.update(new ModelConfigCommand(1L, null, null, null, null, null, null, null, null, null));
        assertEquals(ReasoningEffort.OFF, existing.getReasoningEffort());

        service.update(new ModelConfigCommand(1L, null, null, null, null, null, null, null, null, ""));
        assertNull(existing.getReasoningEffort(), "空串表示回到跟随全局");
        assertNull(service.findById(1L).getData().getReasoningEffort());

        ClientException invalid = assertThrows(ClientException.class, () -> service.update(
                new ModelConfigCommand(1L, null, null, null, null, null, null, null, null, "turbo")));
        assertTrue(invalid.getMessage().contains("turbo"));
        assertNull(existing.getReasoningEffort(), "非法档位不得落库");
    }

    @Test
    void jsonRoundTripKeepsTheModelLevelEffort() {
        ModelConfigRepositoryImpl repositoryImpl = new ModelConfigRepositoryImpl(directory.resolve("models.json").toString());
        ModelConfig model = model(null);
        model.changeReasoningEffort(ReasoningEffort.XHIGH);

        Long id = repositoryImpl.saveAndReturnId(model);

        assertEquals(ReasoningEffort.XHIGH, repositoryImpl.findById(id).orElseThrow().getReasoningEffort());
    }

    private ModelConfig model(Long id) {
        return new ModelConfig(id, "https://example.invalid", "key", "model", null, false);
    }
}
