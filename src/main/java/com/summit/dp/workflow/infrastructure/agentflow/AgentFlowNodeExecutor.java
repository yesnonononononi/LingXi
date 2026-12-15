package com.summit.dp.workflow.infrastructure.agentflow;

import com.summit.core.agent.AgentRequest;
import com.summit.core.agent.Execution;
import com.summit.core.conversation.event.TokenInfo;
import com.summit.core.conversation.message.AiMessageEntity;
import com.summit.dp.agent.application.service.AgentService;
import com.summit.dp.agent.application.vo.AgentVO;
import com.summit.dp.agentflow.application.vo.WorkflowNodeRunVO;
import com.summit.dp.agentflow.application.vo.WorkflowRunVO;
import com.summit.dp.execution.ExecutionAttributes;
import com.summit.dp.session.application.service.ModelContextService;
import com.summit.dp.turn.domain.model.ChatTurnStatus;
import com.summit.dp.workflow.application.chat.SessionContextEntity;
import com.summit.dp.workflow.infrastructure.harness.agent.SubAgent;
import com.summit.dp.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.function.Predicate;

/**
 * 执行一个冻结节点：把节点正文交给它绑定的 Agent 跑一轮独立子执行，再把结论原样带回给调度方。
 *
 * <p><b>这里不抛异常</b>：节点执行的任何失败（Agent 没了、模型不可用、执行崩了）都收成一份失败结论
 * 交回调度方 —— 失败是业务分支的正常输入，抛出去只会让整条运行莫名收场。</p>
 *
 * <p><b>挂起不是失败</b>：节点执行碰到命令审批会挂起，这时执行还没结束，审批通过后由框架在另一条
 * 线程上接着跑。本类把挂起原样交回调度方，再用 {@link #awaitTerminal} 等到它真的进终态。</p>
 *
 * <p><b>为什么复用 {@link SubAgent} 这个框架入口</b>：节点执行与委派子执行是同一类东西
 * （独立子会话、独立执行行、共享会话的工作区与档位）。节点执行不写 {@code ROOT_EXECUTION_ID}，
 * 因此不会被当成协作子代理去发「成员已完成」的邮件、也不会占住任何根执行的收尾。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AgentFlowNodeExecutor {

    private final SubAgent subAgent;
    private final AgentFlowNodeRequestFactory requestFactory;
    private final AgentService agentService;
    private final SessionExecutionRegistry registry;
    private final ReviewEvidenceCollector evidence;
    private final AgentFlowExecutionWatcher watcher;
    private final AgentFlowSubSessionRecorder subSessionRecorder;
    private final ModelContextService modelContextService;

    /**
     * 执行一个节点。
     *
     * @param run              所属运行实例
     * @param node             本次执行的冻结节点
     * @param taskText         组装好的节点输入正文
     * @param onExecutionReady 执行建立后的登记回调：返回 {@code false} 表示登记前已收到停止意图，不再启动执行
     */
    public AgentFlowNodeResult execute(WorkflowRunVO run, WorkflowNodeRunVO node, String taskText,
                                       Predicate<AgentFlowNodeExecutionHandle> onExecutionReady) {
        AgentVO agent = agentService.findById(node.agentId()).getData();
        if (agent == null) {
            return AgentFlowNodeResult.failed("节点绑定的 Agent 不存在: " + node.agentId(), null, 0L);
        }
        long startedAt = System.currentTimeMillis();
        AgentRequest request;
        try {
            request = requestFactory.build(run, node, agent, taskText);
        } catch (RuntimeException error) {
            log.warn("节点执行请求组装失败: runId={}, node={}, reason={}", run.id(), node.title(), error.toString());
            return AgentFlowNodeResult.failed("节点执行请求组装失败: " + error.getMessage(),
                    agent.getModelId(), 0L);
        }
        Long subSessionId = parseSubSessionId(request);
        if (subSessionId != null) {
            try {
                subSessionRecorder.record(run, request, subSessionId, agent, taskText);
            } catch (RuntimeException error) {
                log.warn("节点子会话落账失败: runId={}, node={}, reason={}", run.id(), node.title(), error.toString());
                return AgentFlowNodeResult.failed("节点子会话建行失败: " + error.getMessage(),
                        agent.getModelId(), 0L);
            }
        }
        Execution created;
        try {
            created = SessionContextEntity.runWithSubSession(run.sessionId(), agent.getId(),
                    () -> subAgent.createExecution(request));
        } catch (RuntimeException error) {
            subSessionRecorder.markTerminalQuietly(run.sessionId(), request.getExecutionId(), ChatTurnStatus.FAILED);
            log.warn("节点执行未能建立: runId={}, node={}", run.id(), node.title(), error);
            return AgentFlowNodeResult.failed("节点执行未能建立: " + error.getMessage(),
                    agent.getModelId(), 0L);
        }
        if (!onExecutionReady.test(new AgentFlowNodeExecutionHandle(created.getId(), subSessionId))) {
            subSessionRecorder.markTerminalQuietly(run.sessionId(), created.getId(), ChatTurnStatus.CANCELLED);
            return new AgentFlowNodeResult(AgentFlowNodeOutcome.CANCELLED, created.getId(), null,
                    "节点执行被取消", 0L, 0L, System.currentTimeMillis() - startedAt, agent.getModelId(), "");
        }
        Execution finished;
        try {
            finished = SessionContextEntity.runWithSubSession(run.sessionId(), agent.getId(),
                    () -> subAgent.execute(created));
            if (subSessionId != null && finished != null && finished.getMessages() != null) {
                modelContextService.replace(subSessionId, finished.getMessages());
            }
        } catch (RuntimeException error) {
            registry.forceRelease(created.getId());
            log.warn("节点执行失败: runId={}, node={}", run.id(), node.title(), error);
            // 框架入口与 loop 内的失败已自行落终态，这里只把原因带回去，不再重复收口。
            return AgentFlowNodeResult.failed("节点执行失败: " + error.getMessage(), agent.getModelId(),
                    System.currentTimeMillis() - startedAt);
        } catch (Error error) {
            registry.forceRelease(created.getId());
            throw error;
        }
        return toResult(finished, agent.getModelId(), System.currentTimeMillis() - startedAt);
    }

    /**
     * 等到挂起的节点执行真正进入终态，并把它读成一份结论；期间挂起↔续跑跃迁即时通知调度方。
     *
     * <p>耗时累加两段：挂起前跑过的那段加上续跑等待这段 —— 等人工审批的时间不算节点在执行，
     * 但也不能把它从账上抹掉。</p>
     *
     * @param suspended        上次拿到的挂起结论
     * @param onResumed        审批通过、进入续跑时的回调
     * @param onSuspendedAgain 同一节点内再次挂起时的回调
     * @return 终态结论
     */
    public AgentFlowNodeResult awaitTerminal(AgentFlowNodeResult suspended,
                                             Runnable onResumed,
                                             Runnable onSuspendedAgain) {
        long waitStartedAt = System.currentTimeMillis();
        Execution finished = watcher.awaitTerminal(suspended.executionId(), onResumed, onSuspendedAgain);
        return toResult(finished, suspended.modelId(),
                suspended.durationMs() + (System.currentTimeMillis() - waitStartedAt));
    }

    /** 把终态执行翻成结论：跑完 / 又被挂起 / 被取消 / 失败四档各带自己的结论与证据。 */
    private AgentFlowNodeResult toResult(Execution execution, Long modelId, long durationMs) {
        TokenInfo usage = TokenInfo.from(execution.getTokenUsage());
        long inputTokens = toLong(usage == null ? null : usage.inputTokenCount());
        long outputTokens = toLong(usage == null ? null : usage.outputTokenCount());
        String output = outputText(execution);
        String evidenceSummary = evidence.collect(execution.getId());
        AgentFlowNodeOutcome outcome = switch (execution.getExecutionState()) {
            case COMPLETED -> AgentFlowNodeOutcome.COMPLETED;
            case SUSPENDED -> AgentFlowNodeOutcome.SUSPENDED;
            case CANCELLED -> AgentFlowNodeOutcome.CANCELLED;
            default -> AgentFlowNodeOutcome.FAILED;
        };
        String errMsg = switch (outcome) {
            case COMPLETED -> null;
            case SUSPENDED -> "节点执行等人工审批";
            case CANCELLED -> "节点执行被取消";
            case FAILED -> failureText(execution);
        };
        return new AgentFlowNodeResult(outcome, execution.getId(), output, errMsg, inputTokens, outputTokens,
                durationMs, modelId, evidenceSummary);
    }

    private static String failureText(Execution execution) {
        String message = execution.getErrorMessage();
        return message == null || message.isBlank() ? "节点执行失败" : message;
    }

    /** 只取最终答复正文：停在工具轮次时的中间回复不是交付物。 */
    private static String outputText(Execution execution) {
        AiMessageEntity reply = execution.getAiMessage();
        if (reply == null) {
            return null;
        }
        boolean endedOnToolCall = reply.getToolCalls() != null && !reply.getToolCalls().isEmpty();
        return endedOnToolCall ? null : reply.text();
    }

    private static long toLong(Integer value) {
        return value == null ? 0L : value.longValue();
    }

    private static Long parseSubSessionId(AgentRequest request) {
        if (request == null || request.getRuntimeParameters() == null
                || request.getRuntimeParameters().getAttributes() == null) {
            return null;
        }
        Object raw = request.getRuntimeParameters().getAttributes().get(ExecutionAttributes.SESSION_ID);
        if (raw == null) {
            return null;
        }
        try {
            return Long.parseLong(String.valueOf(raw));
        } catch (NumberFormatException ignored) {
            return null;
        }
    }
}
