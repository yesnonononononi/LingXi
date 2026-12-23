package com.summit.lx.cli.domain.model;

import com.summit.lx.shared.artifact.ArtifactSpec;

import java.util.Map;

/**
 * lx CLI 前置 Node 运行时的静态清单模型（{@code node-runtime.json}）。
 *
 * <p>清单是唯一元信息来源；安装状态由磁盘实物与内存下载任务共同推导，不落库。
 * 制品契约复用共享的 {@link ArtifactSpec}。</p>
 */
public final class NodeRuntimeManifest {

    private NodeRuntimeManifest() {
    }

    /** 运行时的安装状态。 */
    public enum InstallStatus {
        NOT_INSTALLED,
        DOWNLOADING,
        INSTALLED,
        FAILED
    }

    /** 清单根节点。 */
    public record Manifest(String version, Map<String, PlatformSpec> platforms) {
        public Manifest {
            platforms = platforms == null ? Map.of() : Map.copyOf(platforms);
        }
    }

    /** 单平台的 Node 运行时制品信息（必备文件等契约在 {@link ArtifactSpec} 里）。 */
    public record PlatformSpec(Long sizeBytes, ArtifactSpec artifacts) {
    }
}
