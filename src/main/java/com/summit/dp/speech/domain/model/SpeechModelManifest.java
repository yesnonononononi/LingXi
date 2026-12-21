package com.summit.dp.speech.domain.model;

import java.util.List;
import java.util.Map;

/**
 * 本地语音模型与预编译推理运行时的静态清单模型。
 *
 * <p>清单本身是唯一元信息来源；安装状态由磁盘实物与内存下载任务共同推导，不落库。</p>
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

    /**
     * 下载制品契约：主地址、国内镜像、SHA-256 摘要、解压后必备文件、装完要删的文件与可选的文本正则化规则列表。
     *
     * <p>{@code prune} 只列引擎用不到的体积大户（如没接线的 ITN 规则包），
     * 与 {@code requiredFiles} 或 {@code ruleFsts} 重叠即加载清单就报错。</p>
     */
    public record ArtifactSpec(
            String primaryUrl,
            String mirrorUrl,
            String sha256,
            List<String> requiredFiles,
            List<String> prune,
            List<String> ruleFsts
    ) {
        public ArtifactSpec {
            requiredFiles = requiredFiles == null ? List.of() : List.copyOf(requiredFiles);
            prune = prune == null ? List.of() : List.copyOf(prune);
            ruleFsts = ruleFsts == null ? List.of() : List.copyOf(ruleFsts);
            for (String name : prune) {
                if (requiredFiles.contains(name)) {
                    throw new IllegalArgumentException("清单的 prune 与必备文件重叠: " + name);
                }
                if (ruleFsts.contains(name)) {
                    throw new IllegalArgumentException("清单的 prune 与 ruleFsts 重叠: " + name);
                }
            }
        }

        /** 未声明 {@code ruleFsts} 时的兼容构造入口。 */
        public ArtifactSpec(String primaryUrl, String mirrorUrl, String sha256,
                            List<String> requiredFiles, List<String> prune) {
            this(primaryUrl, mirrorUrl, sha256, requiredFiles, prune, List.of());
        }

        /**
         * 校验制品元数据是否完整；缺失任一校验项时返回明确原因，绝不静默跳过校验。
         *
         * @return 不可下载原因；可下载时返回 {@code null}
         */
        public String unavailableReason() {
            if (primaryUrl == null || primaryUrl.isBlank()) {
                return "清单缺少下载地址";
            }
            if (sha256 == null || sha256.isBlank()) {
                return "清单缺少校验摘要(sha256)";
            }
            if (requiredFiles.isEmpty()) {
                return "清单缺少必备文件列表";
            }
            return null;
        }

        /** 制品是否具备完整下载与校验条件。 */
        public boolean isDownloadable() {
            return unavailableReason() == null;
        }
    }
}
