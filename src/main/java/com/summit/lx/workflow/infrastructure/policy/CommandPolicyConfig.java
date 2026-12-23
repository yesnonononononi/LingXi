package com.summit.lx.workflow.infrastructure.policy;

import com.summit.core.runtime.loop.LoopInterceptor;
import com.summit.lx.sandbox_security.application.TerminalSecurityPolicy;
import com.summit.lx.toolcall.application.convert.ToolCallConverter;
import com.summit.lx.workflow.application.decision.ApprovalCardRegistrar;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 审批由业务侧统一裁决，登记后暂停执行，批准后才进入命令执行器。 */
@Configuration(proxyBeanMethods = false)
public class CommandPolicyConfig {

    /** 本业务的挂起话题：框架不知道它的含义，前端按它渲染审批卡片。 */
    public static final String APPROVAL_TOPIC = "command.approval";

    public LoopInterceptor commandApprovalPolicy(ApprovalCardRegistrar approvalCards, ToolCallConverter converter) {
        return commandApprovalPolicy(approvalCards, converter, null);
    }

    @Bean
    public LoopInterceptor commandApprovalPolicy(ApprovalCardRegistrar approvalCards, ToolCallConverter converter,
                                                 TerminalSecurityPolicy security) {
        return new CommandApprovalPolicy(approvalCards, converter, security);
    }
}
