import http from './interceptor';
import {classifyResult, resolveUserFacingMessage} from './interceptor';
import type {Result} from './types';
import type {
  WorkflowCommand,
  WorkflowId,
  WorkflowJudgeDecision,
  WorkflowNodeRunVO,
  WorkflowRunVO,
  WorkflowVO,
} from '../types/workflow';

/**
 * 工作流模板与运行实例的 HTTP 入口。
 *
 * <p>全部走 `Result<T>` 包装（成功码 1）：保存校验（自环、悬空后继、成功链路成环）与「会话正在执行」
 * 这类拒绝都表现为 HTTP 200 + 非成功 `code` + `errMsg`，文案由 {@link workflowFailureMessage} 取用 ——
 * 前端不自行实现一套拓扑校验去和后端比严。</p>
 */
export class WorkflowAPI {
  /** 模板列表：`/workflow <模板标题>` 按标题定位标签时读它。 */
  static list(): Promise<Result<WorkflowVO[]>> {
    return http.get<any, Result<WorkflowVO[]>>('/workflows');
  }

  static detail(id: WorkflowId): Promise<Result<WorkflowVO>> {
    return http.get<any, Result<WorkflowVO>>(`/workflows/${encodeURIComponent(id)}`);
  }

  /** 新建模板：整张节点图一次提交。 */
  static create(command: WorkflowCommand): Promise<Result<WorkflowVO>> {
    return http.post<any, Result<WorkflowVO>>('/workflows', command);
  }

  static update(id: WorkflowId, command: WorkflowCommand): Promise<Result<WorkflowVO>> {
    return http.put<any, Result<WorkflowVO>>(`/workflows/${encodeURIComponent(id)}`, command);
  }

  static remove(id: WorkflowId): Promise<Result<void>> {
    return http.delete<any, Result<void>>(`/workflows/${encodeURIComponent(id)}`);
  }

  /**
   * 触发一次运行：立刻返回新建的运行实例（PREPARED），推进在后台异步进行。
   *
   * <p>会话此刻已在执行时后端直接拒绝，原因走 `errMsg`。</p>
   *
   * @param workflowId 要运行的模板
   * @param sessionId 运行归属的会话（节点执行继承它的工作区与权限档位）
   * @param turnId 归属轮次；面板直接触发时不对应某一轮，传 null
   */
  static startRun(
    workflowId: WorkflowId,
    sessionId: string | number,
    turnId: WorkflowId | null = null,
  ): Promise<Result<WorkflowRunVO>> {
    return http.post<any, Result<WorkflowRunVO>>(
      `/workflows/${encodeURIComponent(workflowId)}/runs`,
      {sessionId, turnId},
    );
  }

  /** 某会话下的运行实例列表：运行态的权威快照入口。 */
  static listRuns(sessionId: string | number): Promise<Result<WorkflowRunVO[]>> {
    return http.get<any, Result<WorkflowRunVO[]>>('/workflow-runs', {params: {sessionId}});
  }

  /** 某条运行的节点快照：运行态画布与详情侧栏的唯一数据源。 */
  static nodeRuns(runId: WorkflowId): Promise<Result<WorkflowNodeRunVO[]>> {
    return http.get<any, Result<WorkflowNodeRunVO[]>>(`/workflow-runs/${encodeURIComponent(runId)}/nodes`);
  }

  /**
   * 停止一条运行：当前节点中止、不再启动下一节点，运行与未完成节点落 CANCELLED。
   *
   * <p>已终态的运行再点停止是空动作（后端直接返回）；后续视图靠快照对账跟上。</p>
   *
   * @param runId 要停止的运行实例
   */
  static cancelRun(runId: WorkflowId): Promise<Result<void>> {
    return http.post<any, Result<void>>(`/workflow-runs/${encodeURIComponent(runId)}/cancel`, {});
  }

  /**
   * 对只读裁判故障拍板：运行停在当前节点等这一票，选定后由调度线程接着推进或收口。
   *
   * <p>没有运行在等抉择（已收口、或按钮点慢了）时后端直接拒绝，原因走 `errMsg`。</p>
   *
   * @param runId 停在裁判故障上的运行实例
   * @param decision 用户选定的去向
   */
  static decideJudgeFault(runId: WorkflowId, decision: WorkflowJudgeDecision): Promise<Result<void>> {
    return http.post<any, Result<void>>(
      `/workflow-runs/${encodeURIComponent(runId)}/judge-decision?decision=${encodeURIComponent(decision)}`,
      {},
    );
  }
}

/**
 * 取一次调用失败时给用户看的文案。
 *
 * <p>后端 `errMsg` 本身就是面向用户的句子（含拓扑校验的具体原因），原样展示；
 * 没有 `errMsg` 时按调用方给的场景文案兜底。</p>
 *
 * @param result 失败的响应体
 * @param fallback 没有可用 `errMsg` 时的场景文案
 */
export function workflowFailureMessage(result: Result<unknown>, fallback: string): string {
  return resolveUserFacingMessage(classifyResult(result), fallback);
}
