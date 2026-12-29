package com.summit.lx.git.domain.model;

import com.summit.lx.shared.artifact.ArtifactSpec;

import java.util.Map;

/**
 * Git 运行时套件的静态清单模型（{@code git-runtime.json}）。
 *
 * <p>清单是唯一元信息来源；安装状态由磁盘实物与内存下载任务共同推导，不落库。
 * 制品契约复用共享的 {@link ArtifactSpec}。</p>
 */
public final class GitRuntimeManifest {

    private GitRuntimeManifest() {
    }

    /** 清单根节点；平台键取 {@code PlatformId} 的归一化标识（如 {@code win-x64} / {@code linux-x64}）。 */
    public record Manifest(String version, Map<String, PlatformSpec> platforms) {
        public Manifest {
            platforms = platforms == null ? Map.of() : Map.copyOf(platforms);
        }
    }

    /** 单平台的 Git 套件制品信息（轻量版 git，含基本功能所需文件）。 */
    public record PlatformSpec(Long sizeBytes, ArtifactSpec artifacts) {
    }
}
