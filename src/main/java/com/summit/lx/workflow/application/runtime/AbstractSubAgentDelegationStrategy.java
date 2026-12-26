package com.summit.lx.workflow.application.runtime;

import com.summit.core.tool.ToolExecuteResult;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.workflow.infrastructure.lifecycle.ExecutionCoordination;
import com.summit.lx.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.SubAgentToolScope;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.result.AsyncDelegationResultRenderer;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.session.SubSessionResolver;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.session.SubSessionTarget;
import lombok.extern.slf4j.Slf4j;

/**
 * 子代理异步委派通用模板底座。
 *
 * <p>收口所有类别共用的核心不变量：
 * <ol>
 *   <li>锁前通过 {@link #precheck} 校验类别前置条件并带出一次性查询产物，避免锁内外重复查询；</li>
 *   <li>同一根会话在 {@code control:{rootSessionId}} 锁内串行化查重、取号、占槽与建行；</li>
 *   <li>先 {@code registerPendingChild} 占槽，再对新会话 {@code createSubSession}，建行失败立即 {@code revokeChild}；</li>
 *   <li>提交到异步提交器后统一渲染结构化受理回执（提交失败的登记撤销由提交方负责）。</li>
 * </ol>
 * </p>
 *
 * @param <C> 锁前预检带入锁内的上下文类型（不需要时用 {@link Void}）
 * @param <P> 锁内构造出的待提交任务载体
 */
@Slf4j
public abstract class AbstractSubAgentDelegationStrategy<C, P extends AbstractSubAgentDelegationStrategy.PreparedSubmission>
        implements SubAgentDelegationStrategy {

    protected final SubSessionResolver subSessionResolver;
    protected final SessionExecutionRegistry sessionExecutionRegistry;
    protected final SubAgentToolScope toolScope;
    protected final AsyncDelegationResultRenderer asyncResultRenderer;

    protected AbstractSubAgentDelegationStrategy(SubSessionResolver subSessionResolver,
                                                 SessionExecutionRegistry sessionExecutionRegistry,
                                                 SubAgentToolScope toolScope,
                                                 AsyncDelegationResultRenderer asyncResultRenderer) {
        this.subSessionResolver = subSessionResolver;
        this.sessionExecutionRegistry = sessionExecutionRegistry;
        this.toolScope = toolScope;
        this.asyncResultRenderer = asyncResultRenderer;
    }

    @Override
    public final ToolExecuteResult delegate(SubAgentDelegationContext context) {
        PrecheckOutcome<C> precheck = precheck(context);
        if (precheck.error() != null) {
            return precheck.error();
        }
        Long rootSessionId = resolveRootSessionId(context);
        String parentCwd = toolScope.resolveParentCwd(rootSessionId);
        boolean newSession = Boolean.TRUE.equals(context.argument().getNewSession());

        synchronized (ExecutionCoordination.monitor("control:" + rootSessionId)) {
            SubSessionTarget target = subSessionResolver.resolve(
                    rootSessionId, context.agent(), newSession, loadLocalPriorMessages());
            Long numericSubSessionId = target.numericSubSessionId();
            P prepared = prepareInLock(context, target, rootSessionId, parentCwd, precheck.value());
            context.argument().setSubSessionId(target.subSessionId());

            String childExecutionId = prepared.childExecutionId();
            try {
                if (!sessionExecutionRegistry.registerPendingChild(rootSessionId, numericSubSessionId,
                        childExecutionId, context.toolExecution().getExecutionId())) {
                    return ToolExecuteResult.err(stoppedCancellationMessage());
                }
            } catch (ClientException e) {
                return ToolExecuteResult.err(e.getMessage() + runningConflictHint());
            }

            if (!target.reused()) {
                try {
                    subSessionResolver.createSubSession(numericSubSessionId, rootSessionId, parentCwd,
                            context.agent(), context.argument().getTask(), fallbackSessionLabel());
                } catch (RuntimeException e) {
                    sessionExecutionRegistry.revokeChild(rootSessionId, numericSubSessionId, childExecutionId);
                    log.warn("子会话建行失败: kind={}, rootSessionId={}, subSessionId={}, agentId={}, executionId={}",
                            context.agent().effectiveKind(), rootSessionId, numericSubSessionId,
                            context.agent().getId(), childExecutionId, e);
                    return ToolExecuteResult.err(createSubSessionFailureMessage(e));
                }
            }

            try {
                submitPrepared(prepared);
            } catch (RuntimeException e) {
                log.warn("委派提交失败，登记撤销由提交方负责: kind={}, rootSessionId={}, subSessionId={}, agentId={}, executionId={}",
                        context.agent().effectiveKind(), rootSessionId, numericSubSessionId,
                        context.agent().getId(), childExecutionId, e);
                return ToolExecuteResult.err(submitFailureMessage(e));
            }
            return asyncResultRenderer.render(target.subSessionId(), context.agent().getId(), context.agent().getName());
        }
    }

    /** 锁前类别预检，可将查询到的只读对象随 {@link PrecheckOutcome} 带入锁内。 */
    protected PrecheckOutcome<C> precheck(SubAgentDelegationContext context) {
        return PrecheckOutcome.pass(null);
    }

    /** 解析根会话标识（默认优先取会话树根，缺失时退回当前会话）。 */
    protected Long resolveRootSessionId(SubAgentDelegationContext context) {
        Long rootSessionId = toolScope.resolveRootSessionId(context.toolExecution());
        return rootSessionId != null ? rootSessionId : toolScope.resolveSessionId(context.toolExecution());
    }

    /** 复用已有子会话时是否加载本地模型上下文。 */
    protected boolean loadLocalPriorMessages() {
        return false;
    }

    /** 新建子会话时的兜底名称标签。 */
    protected abstract String fallbackSessionLabel();

    /** 在 {@code control:} 锁内构造本次待提交的任务载体（包含已确定的子执行 ID）。 */
    protected abstract P prepareInLock(SubAgentDelegationContext context,
                                       SubSessionTarget target,
                                       Long rootSessionId,
                                       String parentCwd,
                                       C prechecked);

    /** 将已准备好的任务提交到对应类别的异步提交器。 */
    protected abstract void submitPrepared(P prepared);

    protected String stoppedCancellationMessage() {
        return "Main session has stopped; cancelled starting sub-agent";
    }

    protected String runningConflictHint() {
        return "; this agent already has a running task; pass newSession=true to start a parallel sub-session";
    }

    protected String createSubSessionFailureMessage(RuntimeException e) {
        return "Failed to create sub-session: " + e.getMessage();
    }

    protected String submitFailureMessage(RuntimeException e) {
        return "Failed to submit delegation: " + e.getMessage();
    }

    /** 锁前预检结果：失败携带错误回执，成功携带一次性解析好的上下文值。 */
    public record PrecheckOutcome<C>(ToolExecuteResult error, C value) {

        public static <C> PrecheckOutcome<C> pass(C value) {
            return new PrecheckOutcome<>(null, value);
        }

        public static <C> PrecheckOutcome<C> reject(ToolExecuteResult error) {
            return new PrecheckOutcome<>(error, null);
        }
    }

    /** 锁内准备完成的任务载体最小契约。 */
    public interface PreparedSubmission {
        String childExecutionId();
    }
}
