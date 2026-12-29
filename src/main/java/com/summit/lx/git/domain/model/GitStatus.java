package com.summit.lx.git.domain.model;

import java.util.List;

/**
 * 工作区状态快照：分支头信息与全部变更条目。
 *
 * <p>字段名即对外接口契约，读模型不再另建一层视图对象。{@code isRepo=false} 表示给定目录不是
 * Git 仓库，此时其余字段为 {@code null} 或空集合，而不是错误。</p>
 *
 * @param isRepo       给定目录是否在 Git 仓库内
 * @param repoRoot     仓库根目录
 * @param branch       当前分支名；分离头指针时为 {@code null}
 * @param headOid      当前 HEAD 提交；尚未提交过时为 {@code null}
 * @param detached     是否处于分离头指针状态
 * @param upstream     上游分支；未设置时为 {@code null}
 * @param ahead        领先上游的提交数
 * @param behind       落后上游的提交数
 * @param hasConflicts 工作区是否存在未解决冲突
 * @param entries      变更条目，按路径排序
 */
public record GitStatus(boolean isRepo, String repoRoot, String branch, String headOid, boolean detached,
                        String upstream, int ahead, int behind, boolean hasConflicts,
                        List<GitChange> entries) {

    /** 给定目录不是 Git 仓库时的状态。 */
    public static GitStatus notRepository() {
        return new GitStatus(false, null, null, null, false, null, 0, 0, false, List.of());
    }
}
