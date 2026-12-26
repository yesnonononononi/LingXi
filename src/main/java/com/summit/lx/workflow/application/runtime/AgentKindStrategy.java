package com.summit.lx.workflow.application.runtime;

import com.summit.lx.agent.domain.model.AgentKind;

import java.util.Set;

/**
 * 按 {@link AgentKind} 分发的运行时策略公共契约。
 *
 * <p>新增智能体分类时，只需实现对应链路上的策略接口并声明 {@link #supportedKinds()}，
 * 编排底座会自动完成路由注册与冲突校验，无需在入口或编排层编写分支判定。</p>
 */
public interface AgentKindStrategy {

    /** 声明该策略承接的智能体来源分类集合（不可为空）。 */
    Set<AgentKind> supportedKinds();
}
