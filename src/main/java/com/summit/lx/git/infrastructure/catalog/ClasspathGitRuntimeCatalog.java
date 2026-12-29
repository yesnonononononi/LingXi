package com.summit.lx.git.infrastructure.catalog;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.lx.git.domain.model.GitRuntimeManifest;
import com.summit.lx.shared.platform.PlatformId;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.util.Optional;

/**
 * 从类路径 {@code git-runtime.json} 加载并缓存 Git 运行时套件清单。
 */
@Component
public class ClasspathGitRuntimeCatalog {

    private static final String MANIFEST_RESOURCE = "git-runtime.json";

    private final GitRuntimeManifest.Manifest manifest;

    public ClasspathGitRuntimeCatalog(ObjectMapper objectMapper) {
        ClassPathResource resource = new ClassPathResource(MANIFEST_RESOURCE);
        try (InputStream input = resource.getInputStream()) {
            this.manifest = objectMapper.readValue(input, GitRuntimeManifest.Manifest.class);
        } catch (IOException failure) {
            throw new IllegalStateException("读取 Git 运行时清单失败: " + MANIFEST_RESOURCE, failure);
        }
    }

    /** 返回完整清单。 */
    public GitRuntimeManifest.Manifest manifest() {
        return manifest;
    }

    /** 当前运行平台标识。 */
    public String currentPlatformId() {
        return PlatformId.currentId();
    }

    /** 返回当前平台的运行时套件配置；未覆盖的平台返回空。 */
    public Optional<GitRuntimeManifest.PlatformSpec> runtimeForCurrentPlatform() {
        return Optional.ofNullable(manifest.platforms().get(currentPlatformId()));
    }
}
