package com.summit.lx.workflow.application.runtime;

import cn.hutool.core.util.IdUtil;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.lx.acp.application.AcpPeerRegistryService;
import com.summit.lx.acp.application.port.AcpClient;
import com.summit.lx.acp.domain.AcpPeer;
import com.summit.lx.agent.application.vo.AgentVO;
import com.summit.lx.agent.domain.model.Agent;
import com.summit.lx.agent.domain.model.AgentKind;
import com.summit.lx.execution.ExecutionAttributes;
import com.summit.lx.execution.ExecutionEventMetadata;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.workflow.application.acp.ExternalAcpPromptComposer;
import com.summit.lx.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.SubAgentToolScope;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.delegation.ExternalAsyncDelegationSubmitter;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.delegation.ExternalAsyncDelegationSubmitter.ExternalAsyncDelegationTask;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.result.AsyncDelegationResultRenderer;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.session.SubSessionResolver;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.session.SubSessionTarget;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.EnumSet;
import java.util.Set;

/**
 * 外部 ACP 智能体（{@link AgentKind#EXTERNAL}）子代理委派与取消策略。
 */
@Slf4j
@Component
public class ExternalSubAgentDelegationStrategy
        extends AbstractSubAgentDelegationStrategy<AcpPeer, ExternalSubAgentDelegationStrategy.ExternalPrepared> {

    private static final Set<AgentKind> SUPPORTED = EnumSet.of(AgentKind.EXTERNAL);

    private final AcpPeerRegistryService acpPeerRegistryService;
    private final ExternalAsyncDelegationSubmitter externalAsyncDelegationSubmitter;
    private final AcpClient acpClient;
    /** 外部委派链路的提示词：只放当前渲染语法与被委派 Agent 的人设，随新建远端会话首轮前置。 */
    private final ExternalAcpPromptComposer promptComposer;

    @Autowired
    public ExternalSubAgentDelegationStrategy(SubSessionResolver subSessionResolver,
                                              SessionExecutionRegistry sessionExecutionRegistry,
                                              SubAgentToolScope toolScope,
                                              AsyncDelegationResultRenderer asyncResultRenderer,
                                              @Autowired(required = false) AcpPeerRegistryService acpPeerRegistryService,
                                              @Autowired(required = false) ExternalAsyncDelegationSubmitter externalAsyncDelegationSubmitter,
                                              @Autowired(required = false) AcpClient acpClient,
                                              @Autowired(required = false) ExternalAcpPromptComposer promptComposer) {
        super(subSessionResolver, sessionExecutionRegistry, toolScope, asyncResultRenderer);
        this.acpPeerRegistryService = acpPeerRegistryService;
        this.externalAsyncDelegationSubmitter = externalAsyncDelegationSubmitter;
        this.acpClient = acpClient;
        this.promptComposer = promptComposer;
    }

    @Override
    public Set<AgentKind> supportedKinds() {
        return SUPPORTED;
    }

    @Override
    public ToolExecuteResult validateReadOnlyDelegation(AgentVO agent) {
        return ToolExecuteResult.err("Cannot delegate to an external ACP agent while running in Read-Only mode: "
                + "remote permissions are not enforced locally and read-only safety cannot be guaranteed; use a read-only local agent instead");
    }

    @Override
    protected PrecheckOutcome<AcpPeer> precheck(SubAgentDelegationContext context) {
        if (acpPeerRegistryService == null || externalAsyncDelegationSubmitter == null) {
            return PrecheckOutcome.reject(ToolExecuteResult.err("External ACP delegation is not enabled"));
        }
        try {
            AcpPeer peer = acpPeerRegistryService.requireDelegatable(context.agent().getExternalPeerKey());
            return PrecheckOutcome.pass(peer);
        } catch (ClientException e) {
            return PrecheckOutcome.reject(ToolExecuteResult.err(e.getMessage()));
        }
    }

    @Override
    protected String fallbackSessionLabel() {
        return "外部代理会话";
    }

    @Override
    protected ExternalPrepared prepareInLock(SubAgentDelegationContext context,
                                             SubSessionTarget target,
                                             Long rootSessionId,
                                             String parentCwd,
                                             AcpPeer peer) {
        long childExecutionId = IdUtil.getSnowflakeNextId();
        String childExecutionIdStr = String.valueOf(childExecutionId);
        Long rootExecutionId = ExecutionAttributes.workflowExecutionId(
                context.toolExecution().getAttributes(), context.toolExecution().getExecutionId());
        Long parentTurnId = ExecutionEventMetadata.turnId(context.toolExecution().getEventMetaData());
        Long parsedRevision = ExecutionEventMetadata.parseHistoryRevision(context.toolExecution().getEventMetaData());
        long historyRevision = parsedRevision == null || parsedRevision <= 0L ? 1L : parsedRevision;
        ExternalAsyncDelegationTask task = new ExternalAsyncDelegationTask(
                rootSessionId, target.numericSubSessionId(), parentCwd, rootExecutionId,
                parentTurnId, historyRevision, childExecutionId, context.agent().getId(), target, peer,
                context.argument().getTask(), context.argument().getPrompt(), context.workDir(),
                promptComposer.compose(new ExternalAcpPromptComposer.Request(context.agent().getPrompt())));
        return new ExternalPrepared(childExecutionIdStr, task);
    }

    @Override
    protected void submitPrepared(ExternalPrepared prepared) {
        externalAsyncDelegationSubmitter.submit(prepared.task());
    }

    @Override
    public boolean cancelChild(long rootSessionId, long childSessionId, Agent agent) {
        if (acpClient == null) {
            return false;
        }
        String peerKey = agent.getExternalPeerKey();
        if (peerKey == null || peerKey.isBlank()) {
            return false;
        }
        try {
            acpClient.cancelPeerSession(rootSessionId, peerKey);
            return true;
        } catch (RuntimeException e) {
            log.debug("取消外部 ACP 子会话失败: rootSessionId={}, childSessionId={}, peerKey={}, error={}",
                    rootSessionId, childSessionId, peerKey, e.toString());
            return false;
        }
    }

    @Override
    protected String stoppedCancellationMessage() {
        return "Main session has stopped; cancelled starting external agent";
    }

    @Override
    protected String runningConflictHint() {
        return "; this external agent already has a running task; pass newSession=true to start a parallel sub-session";
    }

    @Override
    protected String createSubSessionFailureMessage(RuntimeException e) {
        return "Failed to create external sub-session: " + e.getMessage();
    }

    @Override
    protected String submitFailureMessage(RuntimeException e) {
        return "Failed to submit external delegation: " + e.getMessage();
    }

    public record ExternalPrepared(String childExecutionId, ExternalAsyncDelegationTask task) implements PreparedSubmission {
    }
}
