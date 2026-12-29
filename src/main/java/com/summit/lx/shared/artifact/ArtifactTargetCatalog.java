package com.summit.lx.shared.artifact;

import java.util.List;

/**
 * 可下载目标来源（领域侧策略）：各依赖链路按自己的清单回答「有哪些目标」。
 *
 * <p>只回答清单内容，不承担状态机职责；状态机由 {@link ArtifactInstallManager} 统一编排。</p>
 */
@FunctionalInterface
public interface ArtifactTargetCatalog {

    /** 清单声明的全部目标（运行时与可选模型）；当前平台无可用条目时返回空列表。 */
    List<ArtifactTarget> targets();
}
