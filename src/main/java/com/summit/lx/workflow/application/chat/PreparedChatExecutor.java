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
import com.summit.lx.workflow.application.turn.TurnPostEndContext;
import com.summit.lx.workflow.application.turn.TurnPostEndProcessor;
import com.summit.lx.workflow.infrastructure.harness.ExecutionIdentity;
import com.summit.lx.workflow.infrastructure.lifecycle.ExecutionCoordination;
import com.summit.lx.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 受理与执行协作：受理把轮次、用户消息与执行行一次提交；执行阶段只跑模型。
 *
 * <p><b>为什么两段要分开</b>：异常发生时必须能判断该回「受理失败」还是「执行失败」——
 * 前者要保留输入让用户重发，后者输入已生效、只需展示失败。混在一个方法里就失去这个判据。</p>
 *
 * <p><b>收尾纪律</b>：运行资格（{@link SessionExecutionRegistry#finishRoot}）由本类在
 * {@code finally} 释放 —— 它必须覆盖模型调用的完整生命周期，否则一次模型异常就把会话
 * 永久锁死在「执行中」，用户再也发不出第二条消息。</p>
 */
@Slf4j
@Component
public class PreparedChatExecutor {

    private final AgentWorkflowOrchestrator agentWorkflowOrchestrator;
    private final RequestPreparer requestPreparer;
    private final ModelContextService modelContextService;
    private final SessionExecutionRegistry sessionExecutionRegistry;
    private final ExecutionControl executionControl;
    /** 启动失败收口口径的唯一实现；本类只声明自己是根会话启动。 */
    private final StartupFailureCloser startupFailureCloser;
    /** 统一启动入口：根与子代理共用同一套「准入 → 提交 → 没能起步的收口」。 */
    private final ExecutionLaunchGateway executionLaunchGateway;
    @Autowired
    private ObjectProvider<InputWakeupService> inputWakeups;
    /** 轮次结束事件的发布器：用 ObjectProvider 断开「执行器 ↔ 待发送派发器」的启动期循环依赖。 */
    @Autowired
    private ObjectProvider<TurnPostEndProcessor> turnPostEnds;
    /** 外部智能体根执行器：按 context.isExternal() 路由，缺省为空以兼容不装配 ACP 的轻量单测。 */
    @Autowired(required = false)
    private ExternalRootExecutor externalRootExecutor;
    private final ExecutorService executorService = Executors.newVirtualThreadPerTaskExecutor();

    /**
     * 手工构造重载：启动入口用同一个收口口径现装。
     *
     * <p>生产的唯一构造器是下面那个（Spring 注入共享实例）；这个重载只为直接 {@code new} 的用例
     * 保留原来的参数个数，避免「新增协作方」把二十几处测试构造点全部掀翻。</p>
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

    /** 生产构造器：由容器注入共享的启动入口。 */
    @Autowired
    public PreparedChatExecutor(AgentWorkflowOrchestrator agentWorkflowOrchestrator,
                                RequestPreparer requestPreparer,
                                ModelContextService modelContextService,
                                SessionExecutionRegistry sessionExecutionRegistry,
                                ExecutionControl executionControl,
                                StartupFailureCloser startupFailureCloser,
                                ExecutionLaunchGateway executionLaunchGateway) {
        if (agentWorkflowOrchestrator == null || requestPreparer == null || modelContextService == null
                || sessionExecutionRegistry == null || executionControl == null
                || startupFailureCloser == null || executionLaunchGateway == null) {
            throw new IllegalArgumentException("执行器协作方不能为空");
        }
        this.agentWorkflowOrchestrator = agentWorkflowOrchestrator;
        this.requestPreparer = requestPreparer;
        this.modelContextService = modelContextService;
        this.sessionExecutionRegistry = sessionExecutionRegistry;
        this.executionControl = executionControl;
        this.startupFailureCloser = startupFailureCloser;
        this.executionLaunchGateway = executionLaunchGateway;
    }

    /**
     * 受理：把业务轮次、用户消息与框架执行行放进同一个事务提交。
     *
     * <p><b>为什么事务根在这里</b>：执行行由框架创建（{@code Agent.createExecution}），而构建执行请求要经
     * 编排器（它又依赖 {@link RequestPreparer}），只有本类能同时持有两者而不构成循环依赖。
     * 也正因为要经过代理，本方法**必须由其他 bean 调用**：内联进 {@code ChatServiceImpl} 会让
     * {@code @Transactional} 静默失效、原子性无声丢失。</p>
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
        Long turnId = requestPreparer.commitUserMessage(context);
        RuntimeContext committed = context.withTurnId(turnId);
        if (committed.isExternal()) {
            requireExternalRootExecutor().admitExecution(committed);
            return committed;
        }
        return committed.withExecution(agentWorkflowOrchestrator.createExecution(committed));
    }

    /** 自动接续复用标准受理，命令身份由实际输入批次生成。 */
    @Transactional
    public RuntimeContext admit(RuntimeContext context, String commandId) {
        Long turnId = requestPreparer.commitUserMessage(context, commandId, commandId);
        RuntimeContext committed = context.withTurnId(turnId);
        if (committed.isExternal()) {
            requireExternalRootExecutor().admitExecution(committed);
            return committed;
        }
        return committed.withExecution(agentWorkflowOrchestrator.createExecution(committed));
    }

    private ExternalRootExecutor requireExternalRootExecutor() {
        if (externalRootExecutor == null) {
            throw new IllegalStateException("外部智能体根执行器未就绪");
        }
        return externalRootExecutor;
    }

    /**
     * 异步提交一次已受理的执行：只跑模型，不建 emitter、不订阅。
     *
     * <p><b>提交走统一启动入口</b>（{@link ExecutionLaunchGateway}）：根与子代理共用同一套
     * 「准入 → 提交 → 没能起步的收口」，「提交本身失败（线程池拒绝）与启动失败同口径收口」
     * 这条才不用在两条链上各写一遍。此时执行从未进入 {@link #run}，它的 {@code finally} 不会执行，
     * 运行资格与轮次收口必须在这条路径上补 —— 否则会话被单飞锁死（用户再也发不出一条），
     * 「已受理」的轮次永远没有终态。</p>
     */
    public void submitAsync(RuntimeContext context) {
        launchGateway().submit(rootLaunchSpec(context));
    }

    /**
     * 提交失败收口：与启动失败同口径把执行 / 轮次收成终态并广播，再释放运行资格。
     *
     * <p><b>本方法不外抛</b>：它只做「收口 + 释放资格」，执行侧收口失败也只告警
     * （见 {@code StartupFailureCloser}）。原始的「线程池已满」必须原样冒泡给调用方 ——
     * 那由 {@link #submitAsync} 抛出，不在这里被换成次生异常。</p>
     *
     * <p>包可见：线程池拒绝难以在单测里稳定复现，暴露这一小步让「拒绝 → 释放资格 + 收口」
     * 这条被漏掉就会锁死会话的路径可被直接验证。调用方只有 {@link #submitAsync}，
     * 不要从别处直接调它。</p>
     */
    void failSubmit(RuntimeContext context, RuntimeException submitFailure) {
        launchGateway().releaseUnstarted(rootLaunchSpec(context), submitFailure);
    }

    /**
     * 根会话的启动请求：准入提交时恒真（运行资格已由受理脚本拿到），
     * 没能起步时释放的是根运行资格 —— 子代理那份撤销是 {@code revokeChild}，两者不可混用。
     */
    private ExecutionLaunchSpec rootLaunchSpec(RuntimeContext context) {
        return new ExecutionLaunchSpec(ExecutionLaunchRole.ROOT, executorService, context.execution(),
                () -> true,
                () -> sessionExecutionRegistry.finishRoot(context.executionContext().rootSessionId(),
                        context.executionContext().executionId()),
                () -> run(context));
    }

    /** 统一启动入口：根与子代理共用，注入而非现建，容器里只有一个实例。 */
    private ExecutionLaunchGateway launchGateway() {
        return executionLaunchGateway;
    }

    /**
     * 跑完一次已受理的执行。
     *
     * <p><b>调用前置</b>：运行资格已由受理脚本通过 {@code beginRoot} 拿到，轮次、用户消息与执行行
     * 已同事务落库。本方法不重复提交、不重复校验单飞 —— 那些都在受理阶段完成了。</p>
     *
     * <p><b>校验必须在 try 内</b>：执行对象缺失时若在 try 之外抛，{@code finally} 不执行、
     * 运行资格不释放，会话被永久锁死。</p>
     *
     * @param context 已带 turnId 与 execution 的上下文
     * @return 本次执行的框架对象（同步入口要拿它的消息集合作返回值）
     */
    public Execution run(RuntimeContext context) {
        if (context != null && context.isExternal()) {
            runExternal(context);
            return null;
        }
        Execution result;
        try {
            result = runLocked(context);
        } catch (RuntimeException | LinkageError failure) {
            publishTurnPostEnd(context, null, failure);
            throw failure;
        }
        publishTurnPostEnd(context, null, null);
        return result;
    }

    private void runExternal(RuntimeContext context) {
        long rootSessionId = context.executionContext().rootSessionId();
        String executionId = context.executionContext().executionId();
        ExecutionState terminalState = null;
        Throwable failure = null;
        try {
            terminalState = requireExternalRootExecutor().run(context);
        } catch (RuntimeException | Error e) {
            failure = e;
            terminalState = ExecutionState.FAILED;
            throw e;
        } finally {
            sessionExecutionRegistry.forceRelease(executionId);
            sessionExecutionRegistry.finishRoot(rootSessionId, executionId);
            // 外部团队指挥者收尾后复查一次是否有成员在本轮结束前发来邮件，避免漏唤醒。
            if (context.teamId() != null && inputWakeups != null) {
                Long numericId = ExecutionIdentity.numericOrNull(executionId);
                if (numericId != null) {
                    inputWakeups.ifAvailable(wakeups -> wakeups.resumeIfInputPending(numericId));
                }
            }
            // 必须在 finishRoot 之后的锁外发布，且覆盖正常与异常终结路径，避免失败时待发送队列永远卡住。
            publishTurnPostEnd(context, terminalState, failure);
        }
    }

    /**
     * 锁外发布「上一轮结束」事件。
     *
     * <p><b>为什么必须在锁外</b>：本方法的调用点刚刚退出 {@code session:} 锁、{@code finishRoot} 也已执行。
     * 若在锁内发布，下游接力查到的 {@code isRootRunning} 仍是 true，会把自己直接跳过 ——
     * 表现就是「排队消息永远不发出」，且没有任何报错。</p>
     *
     * <p>本方法绝不让异常改变 {@link #run} 的返回/抛出语义：轮次已经跑完了。</p>
     */
    private void publishTurnPostEnd(RuntimeContext context, ExecutionState overrideState, Throwable failure) {
        if (turnPostEnds == null) {
            return;
        }
        try {
            TurnPostEndProcessor processor = turnPostEnds.getIfAvailable();
            if (processor == null) {
                return;
            }
            Execution execution = context.execution();
            ExecutionState state = overrideState != null
                    ? overrideState
                    : (execution == null ? null : execution.getExecutionState());
            processor.publish(new TurnPostEndContext(context.executionContext().sessionId(),
                    context.executionContext().rootSessionId(), context.executionContext().executionId(),
                    state,
                    failure == null ? null : failure.getMessage()));
        } catch (RuntimeException | LinkageError publishFailure) {
            log.error("发布轮次结束事件失败: executionId={}",
                    context.executionContext().executionId(), publishFailure);
        }
    }

    private Execution runLocked(RuntimeContext context) {
        long sessionId = context.executionContext().sessionId();
        long rootSessionId = context.executionContext().rootSessionId();
        String executionId = context.executionContext().executionId();
        try {
            Execution execution = context.execution();
            if (execution == null) {
                throw new IllegalStateException("执行未登记：受理事务必须先创建执行");
            }
            Execution result = agentWorkflowOrchestrator.execute(context, execution);
            // 上下文回写也属于旧轮收尾，迟到输入必须等它提交后再受理新轮。
            synchronized (ExecutionCoordination.monitor("session:" + sessionId)) {
                modelContextService.replace(ExecutionIdentity.sessionId(result), result.getMessages());
            }
            return result;
        } catch (LinkageError error) {
            // 异步任务不会把 Error 返回给受理接口，依赖不兼容也必须落失败终态并通知界面。
            IllegalStateException failure = new IllegalStateException(
                    "运行依赖版本不兼容，请重新加载 Maven 依赖并重启后端", error);
            log.error("执行依赖加载失败: executionId={}", executionId, error);
            sessionExecutionRegistry.forceRelease(executionId);
            markStartupFailedQuietly(context, failure);
            throw failure;
        } catch (Error error) {
            // 其余 Error 不走 RuntimeException 兜底，必须在线程退出前落失败终态并记日志。
            IllegalStateException failure = new IllegalStateException("执行发生严重错误: " + error, error);
            log.error("执行发生严重错误: executionId={}", executionId, error);
            sessionExecutionRegistry.forceRelease(executionId);
            markStartupFailedQuietly(context, failure);
            throw error;
        } catch (RuntimeException e) {
            log.error("执行异常终止: executionId={}, sessionId={}", executionId, sessionId, e);
            // 异常若发生在框架 finalizeWithTransaction 注销前，需先释放槽位，否则闭环收口会误判仍在运行。
            sessionExecutionRegistry.forceRelease(executionId);
            markStartupFailedQuietly(context, e);
            throw e;
        } finally {
            // 线程已退出，若框架未正常注销，必须强清运行占用，避免后续取消误判为仍在运行。
            sessionExecutionRegistry.forceRelease(executionId);
            sessionExecutionRegistry.finishRoot(rootSessionId, executionId);
            if (inputWakeups != null && context.execution() != null) {
                inputWakeups.getObject().resumeIfInputPending(Long.parseLong(context.execution().getId()));
            }
        }
    }

    /**
     * 收口「已登记但没能跑起来」的执行。
     *
     * <p>判据与顺序只有一处定义（{@code StartupFailureCloser} 按角色分口径）：这里只声明本次是
     * 根会话启动，不重复判终态、不重复判挂起 —— 那两处判断改错一次就会把「挂起可恢复」收成失败。</p>
     */
    private void markStartupFailedQuietly(RuntimeContext context, RuntimeException cause) {
        Execution execution = context.execution();
        if (execution == null) {
            return;
        }
        startupFailureCloser.closeQuietly(execution, cause, ExecutionLaunchRole.ROOT);
    }

    /** 关闭时停掉执行线程，避免非托管场景下的线程泄漏。 */
    @PreDestroy
    public void close() {
        executorService.shutdownNow();
    }
}
