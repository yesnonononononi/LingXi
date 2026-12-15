package com.summit.dp.workflow.infrastructure.agentflow;

import com.summit.core.agent.AgentRequest;

/**
 * 节点执行的组装产物：可直接交给框架的请求，以及这次执行独占的子会话标识。
 *
 * <p>子会话按「一个节点一次执行一条」在组装时现开，标识随产物一并交回，
 * 调用方不必再从请求属性里反解同一个值。</p>
 *
 * @param request      节点执行请求
 * @param subSessionId 本次执行所属的独立子会话标识
 */
public record AgentFlowNodeRequest(AgentRequest request, long subSessionId) {
}
