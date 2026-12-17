import http from './interceptor';
import {classifyResult, resolveUserFacingMessage} from './interceptor';
import {getApiBaseUrl} from '../utils/apiConfig';
import {authFetch} from '../utils/apiToken';
import type {Result} from './types';
import type {
  WorkflowCommand,
  WorkflowId,
  WorkflowJudgeDecision,
  WorkflowNodeRunVO,
  WorkflowRunFilter,
  WorkflowRunStartCommand,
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
   * <p>需求描述随请求一起冻结：后端先校验目标非空再建运行实例，缺目标直接拒，
   * 原因走 `errMsg`；目标工作区不存在时同样直接拒。</p>
   *
   * @param workflowId 要运行的模板
   * @param command 目标工作区与本次需求描述
   */
  static startRun(
    workflowId: WorkflowId,
    command: WorkflowRunStartCommand,
  ): Promise<Result<WorkflowRunVO>> {
    return http.post<any, Result<WorkflowRunVO>>(
      `/workflows/${encodeURIComponent(workflowId)}/runs`,
      command,
    );
  }

  /**
   * 运行实例列表：运行态的权威快照入口。
   *
   * @param filter 过滤条件，全部缺省时返回最近运行
   */
  static listRuns(filter: WorkflowRunFilter = {}): Promise<Result<WorkflowRunVO[]>> {
    const params: Record<string, string | number> = {};
    if (filter.workspaceId !== null && filter.workspaceId !== undefined && filter.workspaceId !== '') {
      params.workspaceId = filter.workspaceId;
    }
    if (filter.workflowId !== null && filter.workflowId !== undefined && filter.workflowId !== '') {
      params.workflowId = filter.workflowId;
    }
    if (filter.status !== null && filter.status !== undefined && filter.status !== '') {
      params.status = filter.status;
    }
    return http.get<any, Result<WorkflowRunVO[]>>('/workflow-runs', {params});
  }

  /**
   * 订阅一条运行的独立事件流：`GET /workflow-runs/{runId}/events`。
   *
   * <p>与聊天会话的会话级流同构：建立后服务端立即发 READY 帧，此后每 30s 一帧 HEARTBEAT。
   * 走原生 `fetch` 拿 `response.body` 交给 `readSseStream`，不用 `EventSource`。</p>
   *
   * @param runId 运行实例标识
   * @param signal 中止句柄
   */
  static async subscribeRunEvents(runId: WorkflowId, signal?: AbortSignal): Promise<Response> {
    return authFetch(`${getApiBaseUrl()}/workflow-runs/${encodeURIComponent(runId)}/events`, {
      method: 'GET',
      headers: {Accept: 'text/event-stream'},
      signal,
    });
  }

  /**
   * 删除一条终态运行及其全部节点轨迹。
   *
   * <p>未终态的运行后端直接拒绝，原因走 `errMsg`。</p>
   *
   * @param runId 要删除的运行实例
   */
  static deleteRun(runId: WorkflowId): Promise<Result<void>> {
    return http.delete<any, Result<void>>(`/workflow-runs/${encodeURIComponent(runId)}`);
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
