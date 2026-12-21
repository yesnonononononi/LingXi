package com.summit.dp.speech.infrastructure.catalog;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.dp.speech.domain.model.SpeechModelManifest;
import com.summit.dp.speech.domain.model.SpeechPlatform;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Optional;

/**
 * 从类路径 {@code speech-models.json} 加载并缓存本地语音模型与运行时清单。
 */
@Component
public class ClasspathSpeechModelCatalog {

    private static final String MANIFEST_RESOURCE = "speech-models.json";

    private final SpeechModelManifest.Manifest manifest;

    public ClasspathSpeechModelCatalog(ObjectMapper objectMapper) {
        ClassPathResource resource = new ClassPathResource(MANIFEST_RESOURCE);
        try (InputStream input = resource.getInputStream()) {
            this.manifest = objectMapper.readValue(input, SpeechModelManifest.Manifest.class);
        } catch (IOException failure) {
            throw new IllegalStateException("读取本地语音模型清单失败: " + MANIFEST_RESOURCE, failure);
        }
    }

    /** 返回完整清单。 */
    public SpeechModelManifest.Manifest manifest() {
        return manifest;
    }

    /** 返回全部模型清单项。 */
    public List<SpeechModelManifest.ModelSpec> models() {
        return manifest.models();
    }

    /** 按 ID 查找模型条目。 */
    public Optional<SpeechModelManifest.ModelSpec> findModel(String id) {
        if (id == null || id.isBlank()) {
            return Optional.empty();
        }
        return manifest.models().stream().filter(model -> id.equals(model.id())).findFirst();
    }

    /** 当前运行平台标识。 */
    public String currentPlatformId() {
        return SpeechPlatform.currentId();
    }

    /** 返回当前平台的运行时制品配置；未覆盖的平台返回空。 */
    public Optional<SpeechModelManifest.PlatformRuntimeSpec> runtimeForCurrentPlatform() {
        SpeechModelManifest.RuntimeSpec runtime = manifest.runtime();
        if (runtime == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(runtime.platforms().get(currentPlatformId()));
    }
}
