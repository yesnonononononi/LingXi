/**
 * 工作流运行态的实时事件（后端 `AgentFlowEventPublisher`，走会话既有业务事件通道）。
 *
 * <p>载荷只带运行指针（`runId` 等），不带节点正文 —— 它们是「该回查权威快照了」的通知。
 * 界面收到后一律重新拉 `GET /workflow-runs?sessionId=` 与 `GET /workflow-runs/{runId}/nodes`
 * 对账，**不把事件当状态真源**。</p>
 *
 * <p>后端现有事件名：`workflow.run.started` / `workflow.node.started` / `workflow.node.suspended` /
 * `workflow.node.resumed` / `workflow.node.finished` / `workflow.edge.routed` / `workflow.run.suspended` /
 * `workflow.run.resumed` / `workflow.run.finished`。判据收起成「前缀一致」这一条：新增同类事件
 * （如挂起/恢复）不必逐个登记也不会被当成未知事件静默丢掉。</p>
 */
export const WORKFLOW_EVENT_PREFIX = 'workflow.';

/** 一次运行态变化通知：界面只需要知道「哪条运行变了」。 */
export interface WorkflowEventNotice {
  /** 事件名（后端原样下发） */
  type: string;
  /** 归属运行实例 id（后端 `Long`，线上为十进制字符串） */
  runId: string;
}

/**
 * 事件名是否为工作流运行态事件。
 *
 * @param eventName SSE 事件名
 * @returns true = 该帧属于工作流运行态
 */
export function isWorkflowEventName(eventName: string): boolean {
  return eventName.startsWith(WORKFLOW_EVENT_PREFIX);
}

/**
 * 校验并归一一条工作流事件通知。
 *
 * <p>现有事件的载荷都带 `runId`，界面只取它：状态、节点指针、跳转分支的权威值一律回查快照。</p>
 *
 * @param eventName SSE 事件名
 * @param value 帧载荷
 * @returns 归一后的通知；不是工作流事件或形状不合法时返回 null
 */
export function readWorkflowEventNotice(eventName: string, value: unknown): WorkflowEventNotice | null {
  if (!isWorkflowEventName(eventName)) return null;
  if (!value || typeof value !== 'object') return null;
  const runId = (value as Record<string, unknown>).runId;
  if (typeof runId !== 'string' || runId === '') return null;
  return {type: eventName, runId};
}
