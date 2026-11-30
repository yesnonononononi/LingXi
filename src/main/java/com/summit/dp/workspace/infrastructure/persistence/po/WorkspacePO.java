package com.summit.dp.workspace.infrastructure.persistence.po;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * 工作空间的 JSON 记录类型（{@code workspaces.json} 里的单条记录；库内的 {@code workspace} 表已由 V44 退休）。
 *
 * <p>不含类型字段：sandbox / local 只影响「怎么跑」，不影响「工作空间是什么」。
 * 该判定统一由用户的 {@code user_configs.workspace_type} 给出，落库会引入
 * 第二份事实来源，一旦与用户配置不一致就无从判断该信哪个。</p>
 */
@Data
@Builder(toBuilder = true)
@NoArgsConstructor
@AllArgsConstructor
public class WorkspacePO {
    private Long id;
    private String name;
    /** 宿主目录是本地模式与沙箱模式共同使用的真实工作路径。 */
    private String hostDir;
    private Instant createTime;
    private Instant updateTime;
}
