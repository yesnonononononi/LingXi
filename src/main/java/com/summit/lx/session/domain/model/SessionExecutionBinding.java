package com.summit.lx.session.domain.model;

/**
 * 会话执行绑定的两件套：协作团队 / 单 Agent 执行体。
 *
 * <p><b>为什么收敛成记录类</b>：这两个字段同生同灭 —— 它们一起进执行快照
 * （{@code RuntimeContext} 的 {@code AgentSelection}），一起被「本轮执行未结束不许改」的闸门挡住，
 * 一起由 {@code PUT /session/{id}/execution-binding} 整笔覆盖。逐字段传参会让「整笔覆盖」这条语义
 * 散成两个「null 是清空还是不改」的歧义，而它们之间只有一种语义：null = 清空该维。</p>
 *
 * <p><b>权限档位不在这里</b>：它是执行体 Agent 记录上的属性（读侧由 {@code RequestPreparer#resolveBinding}
 * 取），会话不持有也不接本记录；发送意图的锁定语义相反（不锁），走 {@link Session#changeSubmitMode}。</p>
 *
 * @param teamId          协作团队 id；null = 非团队会话（团队优先于单 Agent 身份）
 * @param executorAgentId 单 Agent 执行体 id；本次改造前的存量行为 null，读写两侧都按内置默认智能体解析
 */
public record SessionExecutionBinding(Long teamId, Long executorAgentId) {

    /** 空绑定：非团队、未指定执行体 —— 新建会话的初始值，写侧归一成内置默认智能体 id。 */
    public static SessionExecutionBinding empty() {
        return new SessionExecutionBinding(null, null);
    }

    /** 只绑协作团队（无单 Agent）。 */
    public static SessionExecutionBinding ofTeam(Long teamId) {
        return new SessionExecutionBinding(teamId, null);
    }
}
