package com.summit.lx.workflow.application.runtime;

import org.springframework.stereotype.Component;

import java.util.List;

/** 根会话执行与停止策略路由器。 */
@Component
public class RootAgentExecutionRouter extends AgentKindStrategyRouter<RootAgentExecutionStrategy> {

    public RootAgentExecutionRouter(List<RootAgentExecutionStrategy> strategies) {
        super("根会话执行策略", strategies);
    }
}
