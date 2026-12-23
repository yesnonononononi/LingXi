package com.summit.lx.agent.application.vo;

import com.summit.lx.agent.domain.model.Agent;
import lombok.Data;

import java.util.List;

/** Agent 视图对象（生成骨架） */
@Data
public class AgentVO {
    private Long modelId;
    /** 是否显式跟随默认模型；模型留空且这一位不为真 = 「未配置模型」故障态 */
    private Boolean followDefaultModel;
    private Long id;
    private String name;
    private String description;
    /** 头像（Emoji 或图片 URL），可空 */
    private String avatar;
    /** 是否可作为子代理被委派；非团队会话的可委派目录只列它为真的 Agent */
    private Boolean delegatable;
    private List<String> toolList;
    /** 每次执行预喂给模型的技能名（最多 3 项）；空列表表示不预喂 */
    private List<String> requireSkills;
    private String prompt;
    /** 状态: 1正常 0禁用 */
    private Integer status;
    /** 思考强度（none/low/medium/high/xhigh/max）；空表示沿用全局设置 */
    private String reasoningEffort;
    /** 本 Agent 单次执行的最大模型轮数；空表示未声明，沿用框架默认（500） */
    private Integer maxSteps;
    /** 执行时的权限档位（APPROVAL_REQUIRED / DELEGATED_APPROVAL / FULL_ACCESS）；不可为空，缺省审批模式 */
    private String permissionMode;
    /** 内置 Agent 的稳定主键；用户自建的为空。前端据此展示内置徒标并隐藏删除 */
    private String builtinKey;

    /** 是否为内置默认智能体：与领域模型 {@link Agent#isBuiltinDefault()} 同源。 */
    public boolean isBuiltinDefault() {
        return Agent.BUILTIN_KEY_DEFAULT.equals(builtinKey);
    }
}
