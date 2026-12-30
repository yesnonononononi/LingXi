package com.summit.lx.workflow.application.runtime;

import cn.hutool.core.util.IdUtil;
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
 *   <li>同一根会话在 {@code control:{rootSessionId}} 锁内只做轻量的查重、取号、占槽与建行，
 *       不在锁内读取 JSON 配置或磁盘文件（避免持锁做磁盘 IO，也避免 {@code synchronized} 在 JDK 21 下 pin 载体线程）；</li>
 *   <li>锁内先 {@code registerPendingChild} 占槽，再对新会话 {@code createSubSession}，建行失败立即 {@code revokeChild}；</li>
 *   <li>锁外通过 {@link #prepare} 组装重型委派请求并提交；锁外组装失败时立即撤销占位并回收新建的子会话行。</li>
 * </ol>
 * </p>
 *
 * @param <C> 锁前预检带入的上下文类型（不需要时用 {@link Void}）
 * @param <P> 锁外构造出的待提交任务载体
 */
@Slf4j
public abstract class AbstractSubAgentDelegationStrategy<C, P>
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

        SubSessionTarget target;
        Long numericSubSessionId;
        long childExecutionId;
        String childExecutionIdStr;
        synchronized (ExecutionCoordination.monitor("control:" + rootSessionId)) {
            target = subSessionResolver.resolve(
                    rootSessionId, context.agent(), newSession, loadLocalPriorMessages());
            numericSubSessionId = target.numericSubSessionId();
            childExecutionId = IdUtil.getSnowflakeNextId();
            childExecutionIdStr = String.valueOf(childExecutionId);

            try {
                if (!sessionExecutionRegistry.registerPendingChild(rootSessionId, numericSubSessionId,
                        childExecutionIdStr, context.toolExecution().getExecutionId())) {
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
                    sessionExecutionRegistry.revokeChild(rootSessionId, numericSubSessionId, childExecutionIdStr);
                    log.warn("子会话建行失败: kind={}, rootSessionId={}, subSessionId={}, agentId={}, executionId={}",
                            context.agent().effectiveKind(), rootSessionId, numericSubSessionId,
                            context.agent().getId(), childExecutionIdStr, e);
                    return ToolExecuteResult.err(createSubSessionFailureMessage(e));
                }
            }
        }

        context.argument().setSubSessionId(target.subSessionId());
        P prepared;
        try {
            prepared = prepare(new DelegationPreparation<>(
                    context, target, rootSessionId, parentCwd, childExecutionId, precheck.value()));
        } catch (RuntimeException | Error e) {
            abandonReservedChild(rootSessionId, numericSubSessionId, childExecutionIdStr, target);
            throw e;
        }

        try {
            submitPrepared(prepared);
        } catch (RuntimeException e) {
            log.warn("委派提交失败，登记撤销由提交方负责: kind={}, rootSessionId={}, subSessionId={}, agentId={}, executionId={}",
                    context.agent().effectiveKind(), rootSessionId, numericSubSessionId,
                    context.agent().getId(), childExecutionIdStr, e);
            return ToolExecuteResult.err(submitFailureMessage(e));
        }
        return asyncResultRenderer.render(target.subSessionId(), context.agent().getId(), context.agent().getName());
    }

    /** 锁外组装失败时撤销已占用的子登记并回收本次新建的子会话行（复用行不删）。 */
    private void abandonReservedChild(Long rootSessionId, Long numericSubSessionId,
                                      String childExecutionId, SubSessionTarget target) {
        sessionExecutionRegistry.revokeChild(rootSessionId, numericSubSessionId, childExecutionId);
        if (!target.reused()) {
            subSessionResolver.discardSubSession(numericSubSessionId);
        }
    }

    /** 锁前类别预检，可将查询到的只读对象随 {@link PrecheckOutcome} 带入锁外组装阶段。 */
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

    /** 在 {@code control:} 锁外构造本次待提交的任务载体（使用锁内已登记的子执行 ID）。 */
    protected abstract P prepare(DelegationPreparation<C> preparation);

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

    /**
     * 锁内占位完成后交给子类在锁外组装请求的上下文载体。
     *
     * @param context          委派工具入参与目标智能体信息
     * @param target           锁内解析好的子会话目标（复用或新派）
     * @param rootSessionId    根会话标识
     * @param parentCwd        父会话工作目录
     * @param childExecutionId 锁内已占位的子执行标识
     * @param prechecked       锁前预检产物
     */
    public record DelegationPreparation<C>(SubAgentDelegationContext context,
                                           SubSessionTarget target,
                                           Long rootSessionId,
                                           String parentCwd,
                                           long childExecutionId,
                                           C prechecked) {

        public String childExecutionIdStr() {
            return String.valueOf(childExecutionId);
        }
    }
}
