package com.summit.dp.speech.domain.model;

import com.summit.dp.shared.artifact.ArtifactSpec;

import java.util.List;
import java.util.Map;

/**
 * 本地语音模型与预编译推理运行时的静态清单模型。
 *
 * <p>清单本身是唯一元信息来源；安装状态由磁盘实物与内存下载任务共同推导，不落库。
 * 制品契约（地址、摘要、必备文件、prune 与解压白名单）统一用共享的 {@link ArtifactSpec}。</p>
 */
public final class SpeechModelManifest {

    private SpeechModelManifest() {
    }

    /** 模型或运行时的安装状态。 */
    public enum InstallStatus {
        NOT_INSTALLED,
        DOWNLOADING,
        INSTALLED,
        FAILED
    }

    /** 清单根节点。 */
    public record Manifest(RuntimeSpec runtime, List<ModelSpec> models) {
        public Manifest {
            models = models == null ? List.of() : List.copyOf(models);
        }
    }

    /** 推理运行时定义，按平台映射预编译包。 */
    public record RuntimeSpec(String version, String engineType, Map<String, PlatformRuntimeSpec> platforms) {
        public RuntimeSpec {
            platforms = platforms == null ? Map.of() : Map.copyOf(platforms);
        }
    }

    /** 单平台的预编译运行时制品信息。 */
    public record PlatformRuntimeSpec(Long sizeBytes, String executable, String synthesisExecutable,
                                      ArtifactSpec artifacts) {
    }

    /** 单条本地离线语音模型清单项。 */
    public record ModelSpec(
            String id,
            String name,
            String description,
            String engineType,
            SpeechCapability capability,
            Long sizeBytes,
            List<String> recommendedFor,
            Map<String, String> qualityByLang,
            ArtifactSpec artifacts
    ) {
        public ModelSpec {
            recommendedFor = recommendedFor == null ? List.of() : List.copyOf(recommendedFor);
            qualityByLang = qualityByLang == null ? Map.of() : Map.copyOf(qualityByLang);
        }

        /** 判断指定语言在该模型下是否明确不可用。 */
        public boolean isLanguageUnsupported(String language) {
            if (language == null || language.isBlank()) {
                return false;
            }
            return "unsupported".equalsIgnoreCase(qualityByLang.get(language));
        }
    }
}
