package com.summit.dp.session.domain.model;

import com.summit.dp.user_configs.application.policy.AgentPermissionMode;

/**
 * 会话执行绑定的三件套：协作团队 / 单 Agent 执行体 / 权限档位。
 *
 * <p><b>为什么收敛成记录类</b>：这三个字段同生同灭 —— 它们一起进执行快照
 * （{@code RuntimeContext} 的 {@code AgentSelection} 与 {@code RunProfile}），
 * 一起被「本轮执行未结束不许改」的闸门挡住，一起由 {@code PUT /session/{id}/execution-binding}
 * 整笔覆盖。逐字段传参会让「三字段整笔覆盖」这条语义散成三个「null 是清空还是不改」的歧义，
 * 而它们之间只有一种语义：null = 清空该维。</p>
 *
 * <p><b>档位无空语义</b>：{@code permission_mode} 列 NOT NULL，缺省
 * {@link AgentPermissionMode#DEFAULT}；入参给 null 一律归到默认档，不落「空档位」。
 * 不可选档位（只读审阅）由 {@link Session#changeExecutionBinding} 拒绝 ——
 * 它是 PLAN / ASK 的收口结果，不是一个可以配给会话的档位。</p>
 *
 * <p><b>发送意图不在这里</b>：{@code submit_mode} 的锁定语义与此相反（不锁），
 * 所以它走 {@link Session#changeSubmitMode} 单独一条路径，不塞进本记录。</p>
 *
 * @param teamId          协作团队 id；null = 非团队会话（团队优先于单 Agent 身份）
 * @param executorAgentId 单 Agent 执行体 id；null = 本会话不是单 Agent 会话
 * @param permissionMode  会话权限档位；null 归一到默认档
 */
public record SessionExecutionBinding(Long teamId, Long executorAgentId, AgentPermissionMode permissionMode) {

    public SessionExecutionBinding {
        permissionMode = permissionMode == null ? AgentPermissionMode.DEFAULT : permissionMode;
    }

    /** 空绑定：非团队、无 Agent、默认档位 —— 新建会话的初始值。 */
    public static SessionExecutionBinding empty() {
        return new SessionExecutionBinding(null, null, AgentPermissionMode.DEFAULT);
    }

    /** 只绑协作团队（无单 Agent、默认档位）。 */
    public static SessionExecutionBinding ofTeam(Long teamId) {
        return new SessionExecutionBinding(teamId, null, AgentPermissionMode.DEFAULT);
    }
}
