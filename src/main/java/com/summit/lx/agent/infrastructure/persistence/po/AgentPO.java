package com.summit.lx.agent.infrastructure.persistence.po;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * Agent 的 JSON 记录类型（{@code agents.json} 里的单条记录；库内的 {@code agent} 表已由 V44 退休）。
 *
 * <p>{@code prompt} / {@code toolList} 在这里是普通字符串字段：JSON 存储不需要 CLOB 类型处理器，
 * 大文本随整条记录一起落文件。</p>
 */
@Data
@Builder(toBuilder = true)
@NoArgsConstructor
@AllArgsConstructor
public class AgentPO {
    private Long id;
    private String name;
    private Long modelId;
    /**
     * 是否显式跟随默认模型。
     *
     * <p>历史记录没有这一位（null）：那时空模型就是跟随默认模型，读取时按 {@code modelId == null}
     * 归一为 true；新写入一律落明确布尔值。</p>
     */
    private Boolean followDefaultModel;
    /** 工具清单 JSON 字符串，如 ["read_file","write_file"] */
    private String toolList;
    /** 预喂技能清单 JSON 字符串，如 ["browser-control"]；最多 3 项 */
    private String requireSkills;
    /** 系统提示词全文 */
    private String prompt;
    private String description;
    private String avatar;
    /** 是否可作为子代理被委派（通用子代理池的准入标记） */
    private Boolean delegatable;
    /** 是否显式跟随默认权限档位；历史记录没有这一位（null），读取时按「没有自定义档位」归一 */
    private Boolean followDefaultPermission;
    /** 执行时的权限档位；跟随默认档位（或历史空值）时为 null */
    private String permissionMode;
    /** 本 Agent 声明的思考强度（none/low/medium/high/xhigh/max）；空表示沿用全局设置 */
    private String reasoningEffort;
    /** 智能体分类（SYSTEM / EXTERNAL / CUSTOM），与 builtinKey / externalPeerKey 严格对应 */
    private String kind;
    /** 内置 Agent 的稳定主键（仅 SYSTEM 使用）；只由启动期种子写入，不经接口修改 */
    private String builtinKey;
    /** 外部 ACP 节点稳定标识（仅 EXTERNAL 使用）；指向 AcpPeer.peerKey */
    private String externalPeerKey;
    /** 本 Agent 单次执行的最大模型轮数；空表示未声明，沿用框架默认（500） */
    private Integer maxSteps;
    private Integer status;
    private Instant createTime;
    private Instant updateTime;
}
