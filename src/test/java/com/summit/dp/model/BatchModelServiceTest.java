package com.summit.dp.model;

import com.summit.dp.model.Infrastructure.repo.ModelConfigRepositoryImpl;
import com.summit.dp.model.application.command.BatchModelCommand;
import com.summit.dp.model.application.service.BatchModelService;
import com.summit.dp.model.application.vo.BatchModelResult;
import com.summit.dp.model.domain.model.ModelCapability;
import com.summit.dp.model.domain.model.ModelConfig;
import com.summit.dp.provider.application.service.ProviderConfigService;
import com.summit.dp.provider.application.vo.ProviderConfigVO;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.support.H2TestDatabase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class BatchModelServiceTest {
    @TempDir Path directory;

    @Test
    void referencesProviderCredentialsAndDeduplicatesWithoutTouchingOtherProviders() {
        ModelConfigRepositoryImpl repository = repository();
        repository.save(new ModelConfig(null, "https://old.invalid", "old", "existing", null, 7L, false));
        repository.save(new ModelConfig(null, "https://other.invalid", "other", "new", null, 8L, false));
        BatchModelService service = new BatchModelService(repository, providers());
        BatchModelResult result = service.add(new BatchModelCommand(7L, List.of("existing", " new ", "new", "another"), false,
                ModelCapability.CHAT));
        assertEquals(2, result.addedCount());
        assertEquals(List.of("existing"), result.skippedNames());
        List<ModelConfig> added = repository.findAll().stream().filter(ModelConfig::isUseProvider).toList();
        assertEquals(2, added.size());
        // 端点不落副本：这些模型跟随提供商，运行时按提供商当前配置解析。
        assertTrue(added.stream().allMatch(model -> model.getProviderConfigId().equals(7L)
                && model.isFollowingProviderEndpoint() && model.getBaseUrl() == null
                && !model.isVision() && model.getApiKey() == null));
        assertThrows(ClientException.class, () -> service.add(new BatchModelCommand(7L, List.of("valid", " "), false, null)));
        assertEquals(4, repository.findAll().size());
    }

    @Test
    void realTransactionRollsBackEarlierWritesAndSerializesConcurrentBatches() throws Exception {
        H2TestDatabase database = H2TestDatabase.create("BatchModelServiceTest");
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            ModelConfigRepositoryImpl repository = spy(repository());
            ProxyFactory factory = new ProxyFactory(new BatchModelService(repository, providers()));
            factory.setProxyTargetClass(true);
            factory.addAdvice(new TransactionInterceptor(new DataSourceTransactionManager(database), new AnnotationTransactionAttributeSource()));
            BatchModelService service = (BatchModelService) factory.getProxy();
            doAnswer(invocation -> {
                ModelConfig model = invocation.getArgument(0);
                if (model.getModelName().equals("fail")) throw new IllegalStateException("模拟写入失败");
                return invocation.callRealMethod();
            }).when(repository).save(any(ModelConfig.class));
            assertThrows(IllegalStateException.class, () -> service.add(new BatchModelCommand(7L, List.of("first", "fail"), false, null)));
            assertTrue(repository.findAll().isEmpty());
            Future<BatchModelResult> first = executor.submit(() -> service.add(new BatchModelCommand(7L, List.of("same"), false, null)));
            Future<BatchModelResult> second = executor.submit(() -> service.add(new BatchModelCommand(7L, List.of("same"), false, null)));
            assertEquals(1, first.get().addedCount() + second.get().addedCount());
            assertEquals(1, repository.findAll().size());
            assertEquals(1, repository().findAll().size());
        } finally {
            executor.shutdownNow();
            database.shutdown();
        }
    }

    @Test
    void sameModelNameCoexistsAcrossPurposesAndBothFollowTheProvider() {
        ModelConfigRepositoryImpl repository = repository();
        BatchModelService service = new BatchModelService(repository, providers());
        service.add(new BatchModelCommand(7L, List.of("tts-1"), false, ModelCapability.CHAT));
        // 同名但用途不同就是另一条记录：朗读行不能被对话行判成重复
        BatchModelResult speech = service.add(new BatchModelCommand(7L, List.of("tts-1"), false, ModelCapability.AUDIO_SPEECH));
        assertEquals(1, speech.addedCount());
        assertTrue(speech.skippedNames().isEmpty());
        assertEquals(0, service.add(new BatchModelCommand(7L, List.of("tts-1"), false, ModelCapability.AUDIO_SPEECH)).addedCount());

        List<ModelConfig> rows = repository.findAll();
        assertEquals(2, rows.size());
        ModelConfig chat = rows.stream().filter(row -> row.getCapability() == ModelCapability.CHAT).findFirst().orElseThrow();
        ModelConfig audio = rows.stream().filter(row -> row.getCapability() == ModelCapability.AUDIO_SPEECH).findFirst().orElseThrow();
        // 两条都跟随提供商：对话端点由基础地址推导，图片/语音路径因厂商而异，跟随时落基础地址。
        assertTrue(chat.isFollowingProviderEndpoint());
        assertTrue(audio.isFollowingProviderEndpoint());
        assertNull(chat.getBaseUrl());
        assertNull(audio.getBaseUrl());
    }

    private ModelConfigRepositoryImpl repository() {
        return new ModelConfigRepositoryImpl(directory.resolve("models.json").toString());
    }

    private ProviderConfigService providers() {
        ProviderConfigService service = mock(ProviderConfigService.class);
        when(service.findAllViews()).thenReturn(List.of(ProviderConfigVO.builder().id(7L).name("提供商")
                .baseUrl("https://provider.invalid/v1")
                .chatEndpoint("https://provider.invalid/v1/chat/completions").build()));
        when(service.findApiKey(7L)).thenReturn(Optional.of("saved-secret"));
        return service;
    }
}
