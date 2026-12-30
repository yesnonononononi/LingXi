package com.summit.lx.workflow.application.chat;

import com.summit.core.agent.Execution;
import com.summit.core.agent.ExecutionState;
import com.summit.core.runtime.loop.ExecutionControl;
import com.summit.lx.session.application.service.ModelContextService;
import com.summit.lx.workflow.application.input.InputWakeupService;
import com.summit.lx.workflow.application.lifecycle.ExecutionLaunchGateway;
import com.summit.lx.workflow.application.lifecycle.ExecutionLaunchRole;
import com.summit.lx.workflow.application.lifecycle.ExecutionLaunchSpec;
import com.summit.lx.workflow.application.lifecycle.StartupFailureCloser;
import com.summit.lx.workflow.application.runtime.LocalRootAgentExecutionStrategy;
import com.summit.lx.workflow.application.runtime.RootAgentExecutionRouter;
import com.summit.lx.workflow.application.runtime.RootAgentExecutionStrategy;
import com.summit.lx.workflow.application.turn.TurnPostEndContext;
import com.summit.lx.workflow.application.turn.TurnPostEndProcessor;
import com.summit.lx.workflow.infrastructure.harness.ExecutionIdentity;
import com.summit.lx.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 根会话受理与执行编排底座：受理把轮次、用户消息与执行行一次提交；执行阶段按
 * {@link RootAgentExecutionRouter} 分发给对应类别的 {@link RootAgentExecutionStrategy}。
 *
 * <p><b>为什么两段要分开</b>：异常发生时必须能判断该回「受理失败」还是「执行失败」——
 * 前者要保留输入让用户重发，后者输入已生效、只需展示失败。混在一个方法里就失去这个判据。</p>
 *
 * <p><b>收尾纪律由本底座统一兜底</b>：无论执行体属于何种 {@code AgentKind}，运行资格释放
 * （{@code forceRelease}/{@code finishRoot}）、待投递输入唤醒检查与锁外 {@code TurnPostEnd}
 * 广播都在本类唯一一条 {@code finally} 链路中完成，各策略只需专注自身执行内核。</p>
 */
@Slf4j
@Component
public class PreparedChatExecutor {

    private final RequestPreparer requestPreparer;
    private final SessionExecutionRegistry sessionExecutionRegistry;
    /** 统一启动入口：根与子代理共用同一套「准入 → 提交 → 没能起步的收口」。 */
    private final ExecutionLaunchGateway executionLaunchGateway;
    /** 按 AgentKind 分发的根会话执行策略路由器。 */
    private final RootAgentExecutionRouter executionRouter;
    @Autowired
    private ObjectProvider<InputWakeupService> inputWakeups;
    /** 草稿首条命令的工作树落地：用 ObjectProvider 延迟取，未装配时只在带工作树意图才报错。 */
    @Autowired
    private ObjectProvider<DraftWorktreeInitializer> draftWorktrees;
    /** 轮次结束事件的发布器：用 ObjectProvider 断开「执行器 ↔ 待发送派发器」的启动期循环依赖。 */
    @Autowired
    private ObjectProvider<TurnPostEndProcessor> turnPostEnds;
    private final ExecutorService executorService = Executors.newVirtualThreadPerTaskExecutor();

    /** 生产构造器：面向策略路由器编排，不依赖任何具体智能体执行实现。 */
    @Autowired
    public PreparedChatExecutor(RequestPreparer requestPreparer,
                                SessionExecutionRegistry sessionExecutionRegistry,
                                ExecutionLaunchGateway executionLaunchGateway,
                                RootAgentExecutionRouter executionRouter) {
        if (requestPreparer == null || sessionExecutionRegistry == null
                || executionLaunchGateway == null || executionRouter == null) {
            throw new IllegalArgumentException("执行器协作方不能为空");
        }
        this.requestPreparer = requestPreparer;
        this.sessionExecutionRegistry = sessionExecutionRegistry;
        this.executionLaunchGateway = executionLaunchGateway;
        this.executionRouter = executionRouter;
    }

    /**
     * 存量单测兼容构造：自动装配默认本地执行策略与启动入口，避免测试构造点大面积修改。
     */
    public PreparedChatExecutor(AgentWorkflowOrchestrator agentWorkflowOrchestrator,
                                RequestPreparer requestPreparer,
                                ModelContextService modelContextService,
                                SessionExecutionRegistry sessionExecutionRegistry,
                                ExecutionControl executionControl,
                                StartupFailureCloser startupFailureCloser) {
        this(agentWorkflowOrchestrator, requestPreparer, modelContextService, sessionExecutionRegistry,
                executionControl, startupFailureCloser, new ExecutionLaunchGateway(startupFailureCloser));
    }

    /** 存量单测兼容构造：携带共享启动入口并装配默认本地执行策略。 */
    public PreparedChatExecutor(AgentWorkflowOrchestrator agentWorkflowOrchestrator,
                                RequestPreparer requestPreparer,
                                ModelContextService modelContextService,
                                SessionExecutionRegistry sessionExecutionRegistry,
                                ExecutionControl executionControl,
                                StartupFailureCloser startupFailureCloser,
                                ExecutionLaunchGateway executionLaunchGateway) {
        this(requestPreparer,
                sessionExecutionRegistry,
                executionLaunchGateway,
                defaultLocalRouter(agentWorkflowOrchestrator, modelContextService,
                        sessionExecutionRegistry, executionControl, startupFailureCloser));
    }

    private static RootAgentExecutionRouter defaultLocalRouter(AgentWorkflowOrchestrator agentWorkflowOrchestrator,
                                                               ModelContextService modelContextService,
                                                               SessionExecutionRegistry sessionExecutionRegistry,
                                                               ExecutionControl executionControl,
                                                               StartupFailureCloser startupFailureCloser) {
        if (agentWorkflowOrchestrator == null || modelContextService == null
                || sessionExecutionRegistry == null || executionControl == null
                || startupFailureCloser == null) {
            throw new IllegalArgumentException("执行器协作方不能为空");
        }
        return new RootAgentExecutionRouter(List.of(new LocalRootAgentExecutionStrategy(
                agentWorkflowOrchestrator, modelContextService, sessionExecutionRegistry, startupFailureCloser)));
    }

    /**
     * 受理：把业务轮次、用户消息与执行行放进同一个事务提交。
     *
     * <p><b>顺序不可交换</b>：创建执行必须在 {@code acceptTurn} 之后 —— 轮次 ID 会写进执行请求的事件
     * 元数据，先建执行会让本轮的 SSE 事件带上空 turnId。</p>
     *
     * <p><b>失败语义</b>：本方法抛出的异常一律是<b>受理失败</b>（整体回滚，三表都不留记录），
     * 与执行阶段的失败严格区分。</p>
     */
    @Transactional
    public RuntimeContext admit(RuntimeContext context) {
        if (context == null || context.pendingUserMessage() == null) {
            return context;
        }
        RuntimeContext relocated = relocateDraftWorktree(context);
        Long turnId = requestPreparer.commitUserMessage(relocated);
        RuntimeContext committed = relocated.withTurnId(turnId);
        return executionRouter.require(committed.agentKind()).admitExecution(committed);
    }

    /** 自动接续复用标准受理，命令身份由实际输入批次生成。 */
    @Transactional
    public RuntimeContext admit(RuntimeContext context, String commandId) {
        // 工作树建在当前事务内：它要么与轮次、用户消息、执行行一起成立，要么连目录一起被清掉。
        RuntimeContext relocated = relocateDraftWorktree(context);
        Long turnId = requestPreparer.commitUserMessage(relocated, commandId, commandId);
        RuntimeContext committed = relocated.withTurnId(turnId);
        return executionRouter.require(committed.agentKind()).admitExecution(committed);
    }

    /** 带工作树意图的草稿首条命令：建树并把会话的 {@code cwd} 迁到新目录，其余轮次原样返回。 */
    private RuntimeContext relocateDraftWorktree(RuntimeContext context) {
        if (context == null || context.pendingUserMessage() == null || context.worktreeIntent() == null) {
            return context;
        }
        DraftWorktreeInitializer initializer = draftWorktrees == null ? null : draftWorktrees.getIfAvailable();
        if (initializer == null) {
            throw new IllegalStateException("未装配草稿工作树初始化器，无法在新工作树中启动");
        }
        return initializer.relocate(context);
    }

    /**
     * 异步提交一次已受理的执行：只跑模型，不建 emitter、不订阅。
     */
    public void submitAsync(RuntimeContext context) {
        executionLaunchGateway.submit(rootLaunchSpec(context));
    }

    /**
     * 提交失败收口：与启动失败同口径把执行 / 轮次收成终态并广播，再释放运行资格。
     */
    void failSubmit(RuntimeContext context, RuntimeException submitFailure) {
        executionLaunchGateway.releaseUnstarted(rootLaunchSpec(context), submitFailure);
    }

    private ExecutionLaunchSpec rootLaunchSpec(RuntimeContext context) {
        return new ExecutionLaunchSpec(ExecutionLaunchRole.ROOT, executorService, context.execution(),
                () -> true,
                () -> sessionExecutionRegistry.finishRoot(context.executionContext().rootSessionId(),
                        context.executionContext().executionId()),
                () -> run(context));
    }

    /**
     * 跑完一次已受理的执行。
     *
     * <p><b>统一底座收尾</b>：先释放运行槽位与根会话单飞锁，再检查待投递输入唤醒，
     * 最后在锁外发布 {@code TurnPostEnd} 事件（覆盖正常返回与异常/错误终结路径）。</p>
     *
     * @param context 已受理的运行上下文
     * @return 本次执行的框架对象（无本地框架执行对象的策略返回 {@code null}）
     */
    public Execution run(RuntimeContext context) {
        long rootSessionId = context.executionContext().rootSessionId();
        String executionId = context.executionContext().executionId();
        RootAgentExecutionStrategy strategy = null;
        RootAgentExecutionStrategy.RootExecutionOutcome outcome = null;
        Throwable failure = null;
        try {
            strategy = executionRouter.require(context.agentKind());
            outcome = strategy.execute(context);
            return outcome == null ? null : outcome.execution();
        } catch (RuntimeException | Error e) {
            failure = e;
            throw e;
        } finally {
            sessionExecutionRegistry.forceRelease(executionId);
            sessionExecutionRegistry.finishRoot(rootSessionId, executionId);
            wakeupPendingInputQuietly(strategy, context, executionId);
            // 必须在 finishRoot 之后的锁外发布，且覆盖正常与异常终结路径，避免失败时待发送队列永远卡住。
            publishTurnPostEnd(context, resolveTerminalState(context, outcome, failure), failure);
        }
    }

    private void wakeupPendingInputQuietly(RootAgentExecutionStrategy strategy,
                                           RuntimeContext context,
                                           String executionId) {
        if (inputWakeups == null || strategy == null || !strategy.shouldWakeupPendingInput(context)) {
            return;
        }
        Long numericId = ExecutionIdentity.numericOrNull(executionId);
        if (numericId == null && context.execution() != null) {
            numericId = ExecutionIdentity.numericOrNull(context.execution().getId());
        }
        if (numericId == null) {
            return;
        }
        Long targetExecutionId = numericId;
        inputWakeups.ifAvailable(wakeups -> wakeups.resumeIfInputPending(targetExecutionId));
    }

    private static ExecutionState resolveTerminalState(RuntimeContext context,
                                                       RootAgentExecutionStrategy.RootExecutionOutcome outcome,
                                                       Throwable failure) {
        if (outcome != null && outcome.terminalState() != null) {
            return outcome.terminalState();
        }
        if (context.execution() != null && context.execution().getExecutionState() != null) {
            return context.execution().getExecutionState();
        }
        return failure != null ? ExecutionState.FAILED : null;
    }

    /**
     * 锁外发布「上一轮结束」事件。
     *
     * <p>本方法绝不让异常改变 {@link #run} 的返回/抛出语义：轮次已经跑完了。</p>
     */
    private void publishTurnPostEnd(RuntimeContext context, ExecutionState state, Throwable failure) {
        if (turnPostEnds == null) {
            return;
        }
        try {
            TurnPostEndProcessor processor = turnPostEnds.getIfAvailable();
            if (processor == null) {
                return;
            }
            processor.publish(new TurnPostEndContext(context.executionContext().sessionId(),
                    context.executionContext().rootSessionId(), context.executionContext().executionId(),
                    state,
                    failure == null ? null : failure.getMessage()));
        } catch (RuntimeException | LinkageError publishFailure) {
            log.error("发布轮次结束事件失败: executionId={}",
                    context.executionContext().executionId(), publishFailure);
        }
    }

    /** 关闭时停掉执行线程，避免非托管场景下的线程泄漏。 */
    @PreDestroy
    public void close() {
        executorService.shutdownNow();
    }
}
