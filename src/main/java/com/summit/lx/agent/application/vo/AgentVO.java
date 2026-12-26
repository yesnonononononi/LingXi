package com.summit.lx.agent.application.vo;

import com.summit.lx.agent.domain.model.Agent;
import com.summit.lx.agent.domain.model.AgentKind;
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
    /** 是否显式跟随默认权限档位；为真时 permissionMode 为空，运行期按继承口径解析 */
    private Boolean followDefaultPermission;
    /** 执行时的权限档位（只读访问 / 审批模式 / 危险审批 / 完全访问）；跟随默认档位时为空 */
    private String permissionMode;
    /** 智能体来源分类（SYSTEM / EXTERNAL / CUSTOM） */
    private String kind;
    /** 内置 Agent 的稳定主键（仅 SYSTEM 使用）；用户自建与外部智能体为空 */
    private String builtinKey;
    /** 外部 ACP 节点标识（仅 EXTERNAL 使用） */
    private String externalPeerKey;

    /** 返回智能体来源分类（缺省为 {@link AgentKind#CUSTOM}）。 */
    public AgentKind effectiveKind() {
        return AgentKind.of(kind);
    }

    /** 是否为外部智能体：与 {@link #effectiveKind()} 同源。 */
    public boolean isExternal() {
        return AgentKind.EXTERNAL.name().equals(kind);
    }

    /** 是否为系统内置智能体。 */
    public boolean isSystem() {
        return AgentKind.SYSTEM.name().equals(kind);
    }

    /** 是否为内置默认智能体：与领域模型 {@link Agent#isBuiltinDefault()} 同源。 */
    public boolean isBuiltinDefault() {
        return isSystem() && Agent.BUILTIN_KEY_DEFAULT.equals(builtinKey);
    }
}
