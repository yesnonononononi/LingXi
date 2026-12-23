package com.summit.lx.agent.application.command;

import lombok.Data;

import java.util.List;

/** Agent 应用层命令 */
@Data
public class AgentCommand {
    private Long id;
    private String name;
    /** 绑定的基座模型；与 {@code followDefaultModel} 互斥。更新时 {@code null} 表示不修改。 */
    private Long modelId;
    /**
     * 显式跟随默认模型。
     *
     * <p>三态：{@code true} = 切到跟随（清掉已绑定模型）；{@code false} = 不跟随，必须同时给出 {@code modelId}；
     * {@code null} = 不修改这一位（仅当同时给了 {@code modelId} 时当作绑定具体模型）。</p>
     */
    private Boolean followDefaultModel;
    private List<String> toolList;
    /** 预喂技能名清单（最多 3 项）；null 表示不修改，空列表表示清空 */
    private List<String> requireSkills;
    private String prompt;
    private String description;
    /** 头像（Emoji 或图片 URL），可空 */
    private String avatar;
    /** 是否可作为子代理被委派；null 表示不修改（更新时）或取默认 false（新建时） */
    private Boolean delegatable;
    /**
     * 显式跟随默认权限档位。
     *
     * <p>三态：{@code true} = 切到跟随（清掉已绑定档位）；{@code false} = 不跟随，必须同时给出
     * {@code permissionMode}；{@code null} = 不修改这一位（仅当同时给了 {@code permissionMode}
     * 时当作绑定具体档位）。</p>
     */
    private Boolean followDefaultPermission;
    /** 权限档位（只读访问 / 审批模式 / 危险审批 / 完全访问）；null 表示不修改，新建时与跟随开关二选一 */
    private String permissionMode;
    /** 思考强度（none/low/medium/high/xhigh/max）：null 不修改，空串=沿用全局设置 */
    private String reasoningEffort;
    /** 单次执行的最大模型轮数：null 不修改，正整数生效 */
    private Integer maxSteps;
}
