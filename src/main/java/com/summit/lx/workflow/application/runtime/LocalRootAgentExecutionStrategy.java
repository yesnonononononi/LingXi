package com.summit.lx.workflow.application.runtime;

import com.summit.core.agent.Execution;
import com.summit.lx.agent.domain.model.AgentKind;
import com.summit.lx.session.application.service.ModelContextService;
import com.summit.lx.workflow.application.chat.AgentWorkflowOrchestrator;
import com.summit.lx.workflow.application.chat.RuntimeContext;
import com.summit.lx.workflow.application.lifecycle.ExecutionLaunchRole;
import com.summit.lx.workflow.application.lifecycle.StartupFailureCloser;
import com.summit.lx.workflow.infrastructure.harness.ExecutionIdentity;
import com.summit.lx.workflow.infrastructure.lifecycle.ExecutionCoordination;
import com.summit.lx.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.EnumSet;
import java.util.Set;

/**
 * 本地智能体（{@link AgentKind#SYSTEM} / {@link AgentKind#CUSTOM}）根会话执行策略。
 *
 * <p>封装本地 Harness 引擎的受理建行、执行调用、模型上下文回写与启动失败收口；
 * 运行资格释放、待投递输入唤醒与锁外轮次结束事件发布由
 * {@link com.summit.lx.workflow.application.chat.PreparedChatExecutor} 底座统一兜底。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class LocalRootAgentExecutionStrategy implements RootAgentExecutionStrategy {

    private static final Set<AgentKind> SUPPORTED = EnumSet.of(AgentKind.SYSTEM, AgentKind.CUSTOM);

    private final AgentWorkflowOrchestrator agentWorkflowOrchestrator;
    private final ModelContextService modelContextService;
    private final SessionExecutionRegistry sessionExecutionRegistry;
    private final StartupFailureCloser startupFailureCloser;

    @Override
    public Set<AgentKind> supportedKinds() {
        return SUPPORTED;
    }

    @Override
    public RuntimeContext admitExecution(RuntimeContext context) {
        return context.withExecution(agentWorkflowOrchestrator.createExecution(context));
    }

    @Override
    public RootExecutionOutcome execute(RuntimeContext context) {
        long sessionId = context.executionContext().sessionId();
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
            return RootExecutionOutcome.ofExecution(result);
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
        }
    }

    @Override
    public boolean shouldWakeupPendingInput(RuntimeContext context) {
        return context != null && context.execution() != null;
    }

    private void markStartupFailedQuietly(RuntimeContext context, RuntimeException cause) {
        Execution execution = context.execution();
        if (execution == null) {
            return;
        }
        startupFailureCloser.closeQuietly(execution, cause, ExecutionLaunchRole.ROOT);
    }
}
