package com.summit.lx.workflow.application.runtime;

import org.springframework.stereotype.Component;

import java.util.List;

/** 根会话准备策略路由器。 */
@Component
public class RootAgentPreparationRouter extends AgentKindStrategyRouter<RootAgentPreparationStrategy> {

    public RootAgentPreparationRouter(List<RootAgentPreparationStrategy> strategies) {
        super("根会话准备策略", strategies);
    }
}
