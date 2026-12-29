package com.summit.lx.git.infrastructure.catalog;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.lx.git.domain.model.GitRuntimeManifest;
import com.summit.lx.shared.artifact.ArtifactSpec;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Git 清单加载契约：占位平台（artifacts 为 null）不挡其余平台，声明了制品的平台必须元数据齐全。 */
class ClasspathGitRuntimeCatalogTest {

    @Test
    void declaredArtifactsAreComplete() {
        ClasspathGitRuntimeCatalog catalog = new ClasspathGitRuntimeCatalog(new ObjectMapper());

        assertFalse(catalog.manifest().platforms().isEmpty());
        for (Map.Entry<String, GitRuntimeManifest.PlatformSpec> entry : catalog.manifest().platforms().entrySet()) {
            ArtifactSpec artifacts = entry.getValue().artifacts();
            if (artifacts != null) {
                assertNull(artifacts.unavailableReason(), () -> "平台 " + entry.getKey() + " 的制品元数据不完整");
            }
        }
    }
}
