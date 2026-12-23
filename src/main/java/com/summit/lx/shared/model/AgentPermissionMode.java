package com.summit.lx.shared.model;

import com.summit.core.workspace.WorkspaceAccessMode;
import com.summit.core.workspace.WorkspaceOptions;

import java.util.Arrays;
import java.util.Map;

/**
 * 智能体权限档位（合并原工作区访问边界与命令审批策略为单一真源）。
 *
 * <p>档位是 <b>Agent 粒度</b>的属性，四档全部可选：每个 Agent 记录自己执行时的命令审批策略、
 * 工作区访问边界与工具集边界（终端 / 写文件 / 计划工具）。「全局权限」就是内置默认智能体
 * （会话未指定执行体时由它执行）的那一份。</p>
 *
 * <p><b>记录上的档位可以没自定义</b>（{@code followDefaultPermission} 为真）：此时根执行继承
 * 内置默认智能体的档位（即全局权限），子执行继承父执行的生效档位。内置默认智能体不允许跟随 ——
 * 它的档位就是全局档位，跟随等于自指。</p>
 *
 * <p>档位之外只有两条独立的一次性判定，都不改写 Agent 记录上的档位：定时任务的档位覆写
 * （无人值守一次一算）优先；单轮 {@code /plan} 快捷命令让本轮以只读访问档位执行并额外放行
 * {@code create_plan}（执行体本身配为只读访问档位时同样允许，计划获批后按执行体真实档位解除临时只读压制）。</p>
 */
public enum AgentPermissionMode {

    /**
     * 只读访问：禁用终端工具、文件写/改/删工具与计划工具（{@code create_plan} / {@code require_choice}），
     * 工作区沙箱也以只读模式挂载。
     */
    READ_ONLY_REVIEW(false, false, false, false, CommandApprovalKind.NONE),

    /**
     * 审批模式：每条命令均需用户审批，文件仅允许在工作区内读写。
     */
    APPROVAL_REQUIRED(true, true, false, true, CommandApprovalKind.EVERY_COMMAND),

    /**
     * 危险审批：仅危险命令需要用户审批，文件仅允许在工作区内读写。
     */
    DELEGATED_APPROVAL(true, true, false, true, CommandApprovalKind.DANGEROUS_ONLY),

    /**
     * 完全访问：命令完全不审批（用户自定义 DENY 规则除外），允许工作区外文件/命令访问。
     */
    FULL_ACCESS(true, true, true, true, CommandApprovalKind.NONE);

    public enum CommandApprovalKind {
        NONE,
        DANGEROUS_ONLY,
        EVERY_COMMAND
    }

    /** 写入框架 attributes 的权威键。 */
    public static final String ATTRIBUTE_KEY = "agent.permission.mode";


    /** 未显式配置时的默认总权限档位。 */
    public static final AgentPermissionMode DEFAULT = APPROVAL_REQUIRED;

    private final boolean allowsWriteTools;
    private final boolean allowsTerminalTools;
    private final boolean allowsOutsideWorkspace;
    private final boolean workspaceWritable;
    private final CommandApprovalKind commandApprovalKind;

    AgentPermissionMode(boolean allowsWriteTools,
                        boolean allowsTerminalTools,
                        boolean allowsOutsideWorkspace,
                        boolean workspaceWritable,
                        CommandApprovalKind commandApprovalKind) {
        this.allowsWriteTools = allowsWriteTools;
        this.allowsTerminalTools = allowsTerminalTools;
        this.allowsOutsideWorkspace = allowsOutsideWorkspace;
        this.workspaceWritable = workspaceWritable;
        this.commandApprovalKind = commandApprovalKind;
    }

    /** 是否允许暴露文件写入/修改/删除工具。 */
    public boolean allowsWriteTools() {
        return allowsWriteTools;
    }

    /** 是否允许暴露终端命令工具（execute_command / manage_command）。 */
    public boolean allowsTerminalTools() {
        return allowsTerminalTools;
    }

    /** 是否允许文件工具改动工作区之外的路径（完全访问档免越界审批）。 */
    public boolean allowsOutsideWorkspace() {
        return allowsOutsideWorkspace;
    }

    /**
     * 是否允许暴露计划与交互类工具（{@code create_plan} / {@code require_choice}）。
     *
     * <p>只有只读访问档位不放行：这一档的语义是「只读评审」，出方案卡与提问卡会让模型停下来
     * 等人拍板，与「直接给结论」相悖。{@code /plan} 轮次虽然同样只读，但它正是为了那张方案卡，
     * 由工具加工层按本轮命令单独例外放行。</p>
     */
    public boolean allowsPlanTools() {
        return this != READ_ONLY_REVIEW;
    }

    /** 底层工作区沙箱是否以可写模式挂载。 */
    public boolean isWorkspaceWritable() {
        return workspaceWritable;
    }

    /** 映射为框架工作区访问档位，用于驱动底层沙箱的文件越界与读写隔离。 */
    public WorkspaceAccessMode toWorkspaceAccessMode() {
        return switch (this) {
            case READ_ONLY_REVIEW -> WorkspaceAccessMode.READ_ONLY;
            case APPROVAL_REQUIRED, DELEGATED_APPROVAL -> WorkspaceAccessMode.READ_WRITE;
            case FULL_ACCESS -> WorkspaceAccessMode.FULL_FILESYSTEM_ACCESS;
        };
    }

    /**
     * 本轮下发给框架的工作区选项：只含访问档位。
     *
     * <p>访问档位是本次执行的属性，与是否绑定工作区无关：未绑定工作区时框架按后端进程工作目录跑，
     * 档位照旧生效。根会话、工序节点、子 Agent 三处请求组装统一取这里，不再各自判断 workspace 是否为空。</p>
     */
    public WorkspaceOptions workspaceOptions() {
        return WorkspaceOptions.builder().accessMode(toWorkspaceAccessMode()).build();
    }

    /** 本档位下的命令审批策略。 */
    public CommandApprovalKind commandApprovalKind() {
        return commandApprovalKind;
    }

    /** 是否要求每条命令执行前都必须由用户确认。 */
    public boolean requiresPerCommandApproval() {
        return commandApprovalKind == CommandApprovalKind.EVERY_COMMAND;
    }

    /** 是否仅在命中危险/高风险规则时才发起命令审批。 */
    public boolean requiresDangerousCommandApproval() {
        return commandApprovalKind == CommandApprovalKind.DANGEROUS_ONLY;
    }

    /** 是否完全跳过命令审批（仅保留用户自定义 DENY）。 */
    public boolean bypassesCommandApproval() {
        return this == FULL_ACCESS;
    }

    public static Map<String, Object> toAttributes(AgentPermissionMode mode) {
        AgentPermissionMode effective = mode == null ? DEFAULT : mode;
        return Map.of(ATTRIBUTE_KEY, effective.name());
    }

    public static AgentPermissionMode from(Map<String, Object> attributes) {
        if (attributes == null) {
            return DEFAULT;
        }
        Object raw = attributes.get(ATTRIBUTE_KEY);
        return raw != null ? parse(raw) : DEFAULT;
    }

    /** 执行属性侧的宽松解析：空值与未知取值一律按默认档位兜底。 */
    public static AgentPermissionMode parse(Object raw) {
        AgentPermissionMode mode = fromRecord(raw);
        return mode == null ? DEFAULT : mode;
    }

    /**
     * 读 Agent 记录上的档位：空白表示这条记录没有自定义档位（返回 {@code null}），
     * 未知取值按默认档位兜底 —— 一条脏记录不该让整张智能体列表打不开。
     */
    public static AgentPermissionMode fromRecord(Object raw) {
        if (raw == null) {
            return null;
        }
        String text = String.valueOf(raw).trim().toUpperCase();
        if (text.isEmpty()) {
            return null;
        }
        try {
            return valueOf(text);
        } catch (IllegalArgumentException invalid) {
            return DEFAULT;
        }
    }

    /**
     * Agent 记录上的自定义档位：勾选「跟随默认档位」即视为未自定义（返回 {@code null}），
     * 否则读记录上的档位名。
     *
     * <p>返回 {@code null} 时由调用方按继承口径解析：根执行继承内置默认智能体的档位（全局权限），
     * 子执行继承父执行的生效档位。</p>
     */
    public static AgentPermissionMode ownMode(String permissionMode, Boolean followDefaultPermission) {
        if (Boolean.TRUE.equals(followDefaultPermission)) {
            return null;
        }
        return fromRecord(permissionMode);
    }

    /**
     * 严格解析入参里的档位名：非法取值明确失败（抛出 {@code IllegalArgumentException}），
     * 空白表示未指定（返回 {@code null}，由调用方按「不修改」或「按默认档」处理）。
     */
    public static AgentPermissionMode parseStrict(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException invalid) {
            throw new IllegalArgumentException(
                    "不支持的权限档位: " + raw + "，可选 " + Arrays.toString(values()));
        }
    }

    /**
     * 解析定时任务允许的权限档位：默认 {@link #READ_ONLY_REVIEW}，支持按任务放宽至
     * {@link #DELEGATED_APPROVAL} 或 {@link #FULL_ACCESS}；不允许 {@link #APPROVAL_REQUIRED}
     * （无人值守任务不支持每条命令弹窗审批）。
     */
    public static AgentPermissionMode parseForScheduledTask(String raw) {
        if (raw == null || raw.isBlank()) {
            return READ_ONLY_REVIEW;
        }
        String normalized = raw.trim().toUpperCase();
        AgentPermissionMode parsed;
        try {
            parsed = valueOf(normalized);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("不支持的定时任务权限档位: " + raw);
        }
        if (parsed == APPROVAL_REQUIRED) {
            throw new IllegalArgumentException("定时任务为无人值守模式，不支持逐条命令审批档位");
        }
        return parsed;
    }
}
