package com.summit.dp.cli.infrastructure.catalog;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.dp.cli.domain.model.NodeRuntimeManifest;
import com.summit.dp.shared.platform.PlatformId;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.util.Optional;

/**
 * 从类路径 {@code node-runtime.json} 加载并缓存 lx CLI 前置 Node 运行时清单。
 */
@Component
public class ClasspathNodeRuntimeCatalog {

    private static final String MANIFEST_RESOURCE = "node-runtime.json";

    private final NodeRuntimeManifest.Manifest manifest;

    public ClasspathNodeRuntimeCatalog(ObjectMapper objectMapper) {
        ClassPathResource resource = new ClassPathResource(MANIFEST_RESOURCE);
        try (InputStream input = resource.getInputStream()) {
            this.manifest = objectMapper.readValue(input, NodeRuntimeManifest.Manifest.class);
        } catch (IOException failure) {
            throw new IllegalStateException("读取 Node 运行时清单失败: " + MANIFEST_RESOURCE, failure);
        }
    }

    /** 返回完整清单。 */
    public NodeRuntimeManifest.Manifest manifest() {
        return manifest;
    }

    /** 当前运行平台标识。 */
    public String currentPlatformId() {
        return PlatformId.currentId();
    }

    /** 返回当前平台的运行时制品配置；未覆盖的平台返回空。 */
    public Optional<NodeRuntimeManifest.PlatformSpec> runtimeForCurrentPlatform() {
        return Optional.ofNullable(manifest.platforms().get(currentPlatformId()));
    }
}
