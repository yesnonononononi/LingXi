package com.summit.dp.shared.artifact;

import java.util.List;

/**
 * 下载制品契约：主地址、镜像地址、SHA-256 摘要、解压后必备文件、装完要删的文件、可选的文本正则化规则列表
 * 与解压白名单（只取其中若干文件时用，空表示全量解压）。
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
        List<String> ruleFsts,
        List<String> keepOnly
) {

    public ArtifactSpec {
        requiredFiles = requiredFiles == null ? List.of() : List.copyOf(requiredFiles);
        prune = prune == null ? List.of() : List.copyOf(prune);
        ruleFsts = ruleFsts == null ? List.of() : List.copyOf(ruleFsts);
        keepOnly = keepOnly == null ? List.of() : List.copyOf(keepOnly);
        for (String name : prune) {
            if (requiredFiles.contains(name)) {
                throw new IllegalArgumentException("清单的 prune 与必备文件重叠: " + name);
            }
            if (ruleFsts.contains(name)) {
                throw new IllegalArgumentException("清单的 prune 与 ruleFsts 重叠: " + name);
            }
        }
    }

    /** 未声明 {@code keepOnly} 的兼容构造入口。 */
    public ArtifactSpec(String primaryUrl, String mirrorUrl, String sha256,
                        List<String> requiredFiles, List<String> prune, List<String> ruleFsts) {
        this(primaryUrl, mirrorUrl, sha256, requiredFiles, prune, ruleFsts, List.of());
    }

    /** 未声明 {@code ruleFsts} 与 {@code keepOnly} 的兼容构造入口。 */
    public ArtifactSpec(String primaryUrl, String mirrorUrl, String sha256,
                        List<String> requiredFiles, List<String> prune) {
        this(primaryUrl, mirrorUrl, sha256, requiredFiles, prune, List.of(), List.of());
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
