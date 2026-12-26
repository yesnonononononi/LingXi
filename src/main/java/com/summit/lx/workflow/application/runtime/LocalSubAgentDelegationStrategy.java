package com.summit.lx.workflow.application.runtime;

import com.summit.core.agent.AgentRequest;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.lx.agent.application.vo.AgentVO;
import com.summit.lx.agent.domain.model.AgentKind;
import com.summit.lx.execution.ExecutionAttributes;
import com.summit.lx.shared.model.AgentPermissionMode;
import com.summit.lx.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.SubAgentToolScope;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.result.AsyncDelegationResultRenderer;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.delegation.AsyncDelegationSubmitter;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.delegation.AsyncDelegationTask;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.delegation.SubAgentRequestFactory;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.session.SubSessionResolver;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.session.SubSessionTarget;
import org.springframework.stereotype.Component;

import java.util.EnumSet;
import java.util.Set;

/**
 * 本地智能体（{@link AgentKind#SYSTEM} / {@link AgentKind#CUSTOM}）子代理委派策略。
 */
@Component
public class LocalSubAgentDelegationStrategy
        extends AbstractSubAgentDelegationStrategy<Void, LocalSubAgentDelegationStrategy.LocalPrepared> {

    private static final Set<AgentKind> SUPPORTED = EnumSet.of(AgentKind.SYSTEM, AgentKind.CUSTOM);

    private final SubAgentRequestFactory requestFactory;
    private final AsyncDelegationSubmitter asyncDelegationSubmitter;

    public LocalSubAgentDelegationStrategy(SubSessionResolver subSessionResolver,
                                           SessionExecutionRegistry sessionExecutionRegistry,
                                           SubAgentToolScope toolScope,
                                           AsyncDelegationResultRenderer asyncResultRenderer,
                                           SubAgentRequestFactory requestFactory,
                                           AsyncDelegationSubmitter asyncDelegationSubmitter) {
        super(subSessionResolver, sessionExecutionRegistry, toolScope, asyncResultRenderer);
        this.requestFactory = requestFactory;
        this.asyncDelegationSubmitter = asyncDelegationSubmitter;
    }

    @Override
    public Set<AgentKind> supportedKinds() {
        return SUPPORTED;
    }

    @Override
    public ToolExecuteResult validateReadOnlyDelegation(AgentVO agent) {
        AgentPermissionMode targetMode = AgentPermissionMode.ownMode(
                agent.getPermissionMode(), agent.getFollowDefaultPermission());
        if (targetMode == null || targetMode == AgentPermissionMode.READ_ONLY_REVIEW) {
            return null;
        }
        return ToolExecuteResult.err("Current execution is in Read-Only mode and can only delegate to read-only agents; "
                + "\"" + agent.getName() + "\" is not read-only; switch to a writable permission mode before delegating");
    }

    @Override
    protected Long resolveRootSessionId(SubAgentDelegationContext context) {
        return toolScope.resolveSessionId(context.toolExecution());
    }

    @Override
    protected boolean loadLocalPriorMessages() {
        return true;
    }

    @Override
    protected String fallbackSessionLabel() {
        return "子代理会话";
    }

    @Override
    protected LocalPrepared prepareInLock(SubAgentDelegationContext context,
                                          SubSessionTarget target,
                                          Long rootSessionId,
                                          String parentCwd,
                                          Void prechecked) {
        AgentRequest request = requestFactory.build(
                context.argument(), context.agent(), context.team(), context.toolExecution(),
                context.workDir(), target.subSessionId(), parentCwd, target.priorMessages());
        Long rootExecutionId = ExecutionAttributes.workflowExecutionId(
                context.toolExecution().getAttributes(), context.toolExecution().getExecutionId());
        AsyncDelegationTask task = new AsyncDelegationTask(
                rootSessionId, target.numericSubSessionId(), parentCwd, rootExecutionId,
                target, context.agent(), context.argument(), context.toolExecution(), request);
        return new LocalPrepared(request.getExecutionId(), task);
    }

    @Override
    protected void submitPrepared(LocalPrepared prepared) {
        asyncDelegationSubmitter.submit(prepared.task());
    }

    public record LocalPrepared(String childExecutionId, AsyncDelegationTask task) implements PreparedSubmission {
    }
}
