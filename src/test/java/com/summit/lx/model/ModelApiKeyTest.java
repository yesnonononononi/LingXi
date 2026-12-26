package com.summit.lx.model;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.conf.VisionModelConfig;
import com.summit.lx.model.application.command.ModelConfigCommand;
import com.summit.lx.model.application.service.ModelServiceImpl;
import com.summit.lx.model.application.vo.RuntimeModel;
import com.summit.lx.model.domain.model.ModelCapability;
import com.summit.lx.model.domain.model.ModelConfig;
import com.summit.lx.model.domain.repo.ModelConfigRepository;
import com.summit.lx.provider.application.service.ProviderConfigService;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.model.ModelHeaderTemplates;
import com.summit.lx.shared.model.PageSlice;
import com.summit.lx.user_configs.application.vo.BypassSettings;
import com.summit.lx.user_configs.application.vo.SettingsView;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ModelApiKeyTest {
    @Test void imageInvocationModeIsSavedAndDoesNotReuseImageGenerationForCompaction() {
        service.add(new ModelConfigCommand(null, "image-name", "https://example.invalid", "key", false,
                null, false, ModelCapability.IMAGE, null));
        ArgumentCaptor<ModelConfig> saved = ArgumentCaptor.forClass(ModelConfig.class);
        verify(repository).save(saved.capture());
        assertEquals(ModelCapability.IMAGE, saved.getValue().getCapability());
        when(repository.findById(1L)).thenReturn(Optional.of(saved.getValue()));
        RuntimeModel runtime = service.resolveRuntimeConfig(1L, null);
        assertEquals(ModelCapability.IMAGE, runtime.capability());
        // 图片族只有一套连接与尺寸选项：压缩复用开关根本不存在于该配置族，取错族会在 imageConfig 上当场报错。
        // 生图族取自己的超时量级（5 分钟）：画一张图起步几十秒，对话的预算会把它当超时。
        assertInstanceOf(VisionModelConfig.class, runtime.config());
        assertEquals(Duration.ofMinutes(5), runtime.imageConfig().getTimeout());
        service.update(new ModelConfigCommand(1L, null, null, null, null, null, null, ModelCapability.CHAT, null));
        assertEquals(ModelCapability.CHAT, saved.getValue().getCapability());
    }
    private final ModelConfigRepository repository = mock(ModelConfigRepository.class);
    private final ModelServiceImpl service = new ModelServiceImpl(repository, mock(ProviderConfigService.class),
            ChatModelPropertiesTestSupport.defaults());

    @Test void runtimeSelectionKeepsTheConnectionAndVisionInOneSnapshot() {
        ModelConfig existing = model("key");
        existing.changeVision(true);
        when(repository.findById(1L)).thenReturn(Optional.of(existing));
        RuntimeModel snapshot = service.resolveRuntimeConfig(1L, null);
        verify(repository).findById(1L);
        existing.changeVision(false);
        existing.changeModelName("gpt-4o");
        assertTrue(snapshot.vision());
        assertEquals("test", snapshot.textConfig().getModelName());
        assertFalse(service.resolveRuntimeConfig(1L, null).vision());
    }

    @Test void visionIsExplicitOnAddAndCanBeDisabledOnEdit() {
        assertThrows(ClientException.class, () -> service.add(new ModelConfigCommand(null, "custom-model", "https://example.invalid", "key", null)));
        service.add(new ModelConfigCommand(null, "custom-model", "https://example.invalid", "key", true));
        ArgumentCaptor<ModelConfig> saved = ArgumentCaptor.forClass(ModelConfig.class);
        verify(repository).save(saved.capture());
        assertTrue(saved.getValue().isVision());

        ModelConfig existing = new ModelConfig(1L, "https://example.invalid", "key", "custom-model", null, true);
        when(repository.findById(1L)).thenReturn(Optional.of(existing));
        assertTrue(service.findById(1L).getData().isVision());
        service.update(new ModelConfigCommand(1L, null, null, null, false));
        assertFalse(existing.isVision());
        assertEquals("custom-model", existing.getModelName());
        assertEquals("key", existing.getApiKey());
        assertFalse(service.findById(1L).getData().isVision());
    }

    @Test void masksTwentyPercentAtEachEndAndHandlesShortValues() {
        assertEquals("01***89", model("0123456789").getMaskedApiKey());
        assertEquals("0***6", model("0123456").getMaskedApiKey());
        assertEquals("***", model("abc").getMaskedApiKey());
        assertEquals("", model("").getMaskedApiKey());
        assertNull(model(null).getMaskedApiKey());
        assertEquals("😀***😄", model("😀😁😂😃😄").getMaskedApiKey());
    }

    @Test void addPersistsOriginalValue() {
        service.add(new ModelConfigCommand(null, "test", "https://example.invalid", "0123456789", false));
        ArgumentCaptor<ModelConfig> saved = ArgumentCaptor.forClass(ModelConfig.class);
        verify(repository).save(saved.capture());
        assertEquals("0123456789", saved.getValue().getApiKey());
    }

    @Test void editPreservesOmittedOrMaskedValuesAndReplacesNewValues() {
        ModelConfig model = model("0123456789");
        when(repository.findById(1L)).thenReturn(Optional.of(model));
        service.update(new ModelConfigCommand(1L, "test", "https://example.invalid", null, false));
        assertEquals("0123456789", model.getApiKey());
        service.update(new ModelConfigCommand(1L, "test", "https://example.invalid", "01***89", false));
        assertEquals("0123456789", model.getApiKey());
        service.update(new ModelConfigCommand(1L, "test", "https://example.invalid", "new-key", false));
        assertEquals("new-key", model.getApiKey());
    }

    @Test void clearWritesAnEmptyDatabaseValueAndReturnsUnconfiguredStatus() {
        ModelConfig model = model("0123456789");
        when(repository.findById(1L)).thenReturn(Optional.of(model));
        service.clearCredential(1L);
        verify(repository).updateById(model);
        assertEquals("", model.getApiKey());
        assertFalse(service.findById(1L).getData().isCredentialConfigured());
    }

    @Test void detailAndListNeverReturnTheFullKey() throws Exception {
        ModelConfig model = model("0123456789");
        when(repository.findById(1L)).thenReturn(Optional.of(model));
        PageSlice<ModelConfig> page = new PageSlice<>(1, 10, 1, List.of(model));
        when(repository.page(1, 10)).thenReturn(page);
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        String detail = mapper.writeValueAsString(service.findById(1L));
        String list = mapper.writeValueAsString(service.list(1, 10));
        assertTrue(detail.contains("01***89"));
        assertTrue(list.contains("01***89"));
        assertFalse(detail.contains("0123456789"));
        assertFalse(list.contains("0123456789"));
    }

    @Test void runtimeConfigUsesOriginalDatabaseKey() {
        when(repository.findById(1L)).thenReturn(Optional.of(model("0123456789")));
        assertEquals("0123456789", service.runtimeConfig(1L, null).getApiKey());
    }

    @Test void bypassConfigTakesItsOwnEffortAndFallsBackToTheGlobalOne() {
        when(repository.findById(1L)).thenReturn(Optional.of(model("key")));
        SettingsView ownEffort = SettingsView.builder()
                .reasoningEffort("high")
                .bypass(new BypassSettings(1L, "minimal", false, false, false, false))
                .build();
        assertEquals("minimal", service.bypassRuntimeModel(1L, ownEffort).textConfig().getReasoningEffort());

        SettingsView followGlobal = SettingsView.builder()
                .reasoningEffort("high")
                .bypass(new BypassSettings(1L, null, false, false, false, false))
                .build();
        assertEquals("high", service.bypassRuntimeModel(1L, followGlobal).textConfig().getReasoningEffort(),
                "没配旁路思考强度时沿用全局档位");
    }

    @Test void bypassModelCarriesItsDynamicHeaderTemplatesIntoTheRuntimeProjection() {
        ModelConfig model = model("key");
        model.changeHeaders(Map.of("X-Static", "static-value", "X-Session", "{{sessionId}}"));
        when(repository.findById(1L)).thenReturn(Optional.of(model));

        RuntimeModel bypass = service.bypassRuntimeModel(1L, null);

        assertEquals(Map.of("X-Static", "static-value"), bypass.textConfig().headersOrEmpty(),
                "静态头随连接冻结，模板不得混进静态头");
        assertEquals(Map.of("X-Session", "s-1"),
                bypass.renderRequestHeaders(ModelHeaderTemplates.HeaderContext.of("s-1", "s-1", null)),
                "旁路投影必须保留动态模板，否则旁路调用发不出会话头");
        assertEquals(Map.of(), bypass.renderRequestHeaders(ModelHeaderTemplates.HeaderContext.EMPTY),
                "上下文缺值的那条请求头整个省略，不发字面占位符");
    }

    @Test void runtimeConfigRejectsMissingAndIncompleteModels() {
        assertThrows(ClientException.class,
                () -> service.runtimeConfig(null, null));
        when(repository.findById(99L)).thenReturn(Optional.empty());
        assertThrows(ClientException.class,
                () -> service.runtimeConfig(99L, null));
        when(repository.findById(1L)).thenReturn(Optional.of(model("")));
        assertThrows(ClientException.class,
                () -> service.runtimeConfig(1L, null));
    }

    private ModelConfig model(String key) {
        return new ModelConfig(1L, "https://example.invalid", key, "test", null, false);
    }
}
