package com.summit.lx.workflow.application.runtime;

import org.springframework.stereotype.Component;

import java.util.List;

/** 子代理委派与取消策略路由器。 */
@Component
public class SubAgentDelegationRouter extends AgentKindStrategyRouter<SubAgentDelegationStrategy> {

    public SubAgentDelegationRouter(List<SubAgentDelegationStrategy> strategies) {
        super("子代理委派策略", strategies);
    }
}
