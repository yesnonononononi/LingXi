import http from './interceptor';
import type {Result} from './types';
import type {
    AgentBatchDeleteRequest,
    AgentBatchModelRequest,
    AgentVO,
    ChatAcceptance,
    ChatCommandReceipt,
    CreateAgentRequest,
    PageResult,
    PendingTaskSnapshot,
    PendingTaskUpdate
} from '../types/chat';
import {isOk} from '../utils/api';
import {toServerSessionId} from '../utils/ids';
import {getApiBaseUrl} from '../utils/apiConfig';
import {authFetch, mediaUrl} from '../utils/apiToken';
import {t} from '../i18n';
import type {ChatCommand} from './dto/chat_command';
import type {ResendCommand} from './dto/resend_command';
import {serializeInputSchemasForSubmit} from '../types/chatInputSchema';
import type {ContextCompactionResult} from '../types/contextCompaction';

const appendFormValue = (form: FormData, key: string, value: string | number | boolean | null | undefined) => {
  if (value !== null && value !== undefined) form.append(key, String(value));
};

/**
 * 是否为「主动中止」引起的错误。
 *
 * <p>{@code AbortSignal} 触发后 {@code fetch} 会以 {@link DOMException}（name=AbortError）拒绝，
 * 调用方据此把「用户点了停止」与「真实网络故障」区分开，不要弹失败提示。</p>
 */
export const isAbortError = (error: unknown): boolean =>
  error instanceof DOMException ? error.name === 'AbortError' : false;



/**
 * 组装聊天请求表单。
 *
 * <p>不含 {@code teamId} 与 {@code agentId}：执行绑定（团队 / 单 Agent 执行体 / 权限档位）
 * 是会话行上的属性，后端按会话记录解析本轮编排身份，请求不再携带。换绑走
 * {@code SessionAPI.updateExecutionBinding}。</p>
 */
const toChatForm = (command: ChatCommand): FormData => {
  const form = new FormData();
  appendFormValue(form, 'input', command.input);
  appendFormValue(form, 'messageId', command.messageId);
  const serverSessionId = toServerSessionId(command.sessionId);
  if (serverSessionId !== null && serverSessionId !== undefined) {
    appendFormValue(form, 'sessionId', serverSessionId);
  }
  appendFormValue(form, 'cwd', command.cwd ?? command.workDir);
  // `plan` 只在本轮确实是 `/plan` 单轮指令时才是 true（服务端缺省 false）。
  if (command.plan) appendFormValue(form, 'plan', 'true');
  appendFormValue(form, 'commandId', command.commandId);
  for (const imageId of command.draftImageIds ?? []) appendFormValue(form, 'draftImageIds', imageId);
  for (const url of command.imageUrl ?? []) appendFormValue(form, 'imageUrl', url);
  for (const attachmentId of command.attachmentIds ?? []) appendFormValue(form, 'attachmentIds', attachmentId);
  if (command.inputSchemas && command.inputSchemas.length > 0) {
    appendFormValue(form, 'inputSchemas', serializeInputSchemasForSubmit(command.inputSchemas));
  }
  // 工作树意图只在真有值时才下发：空串会被服务端当成一个待校验的分支名。
  if (command.worktree) {
    appendFormValue(form, 'worktreeBranch', command.worktree.branch);
    appendFormValue(form, 'worktreeCreateBranch', command.worktree.createBranch);
  }
  return form;
};


/**
 * 组装历史重发表单。
 *
 * <p>附件只走会话附件标识与文件两个字段：客户端不声明类别（分类由服务端白名单判定），
 * 也不回传图片字节（历史缺陷：Data URL 被表单绑定按逗号切碎）。</p>
 *
 * <p>{@code keepAttachmentIds} 缺省表示原附件不动；显式给空数组时传空串 —— 多值参数
 * 只能靠这个空值表达「一个都不保留」。</p>
 */
const toResendForm = (command: ResendCommand): FormData => {
  const form = new FormData();
  appendFormValue(form, 'input', command.input);
  appendFormValue(form, 'messageId', command.messageId);
  const serverSessionId = toServerSessionId(command.sessionId);
  if (serverSessionId !== null && serverSessionId !== undefined) {
    appendFormValue(form, 'sessionId', serverSessionId);
  }
  if (command.keepAttachmentIds) {
    if (command.keepAttachmentIds.length === 0) {
      form.append('keepAttachmentIds', '');
    } else {
      for (const id of command.keepAttachmentIds) appendFormValue(form, 'keepAttachmentIds', id);
    }
  }
  for (const file of command.attachments ?? []) form.append('attachment', file, file.name);
  return form;
};

/**
 * `/compact` 的单次超时预算。
 *
 * <p>压缩是一次同步模型调用，耗时由上下文规模决定，10s 的实例默认值一定会误判；
 * 上限取得比任何一档压缩模型的响应上限都宽，只用来兜住「服务端真挂住」，
 * 不参与正常路径的判定。</p>
 */
const COMPACT_TIMEOUT_MS = 300_000;

/** 6. Agent 对话 API (对应后端 Agent/Chat Controller: /a/completion) */
export class AgentAPI {
  static async chatLimits(): Promise<Result<{ maxImages: number; maxInputChars: number }>> {
    return http.get<any, Result<{ maxImages: number; maxInputChars: number }>>('/a/completion/limits');
  }

  static async stop(sessionId: string | number): Promise<void> {
    await http.post(`/sessions/${encodeURIComponent(String(sessionId))}/cancel`);
  }

  static async suspend(sessionId: string | number): Promise<void> {
    const result = await http.post<unknown, Result<void> | undefined>(`/a/completion/${sessionId}/suspend`);
    if (result && !isOk(result.code)) throw new Error(result.errMsg || t('chat.controls.pauseFailed'));
  }

  /**
   * 手工压缩会话上下文（`/compact`）：压缩后回执最新用量与重算的审计。
   *
   * <p>不带任何参数 —— 命令不接受正文，后端也会拒绝带正文的调用（前端与后端各校验一次，
   * 只在前端拦的话，绕过界面直接打接口就没人管了）。</p>
   *
   * <p><b>必须显式放宽超时</b>：压缩是一次真实模型调用，大上下文几十秒很正常，
   * 而实例默认是 10s。客户端先判超时并不会让服务端停下 —— 它照旧压完并写回会话上下文，
   * 于是用户看到「失败」、用量却已经变了，再点一次又因为「不足 20%」被拒，
   * 两条现象互相矛盾，还会被当成压缩坏了。</p>
   *
   * <p>也不取 `timeout: 0`：压缩没有中途取消的手段，无限期挂着只会让界面永远停在「压缩中」。
   * 这里给一个比任何一档压缩模型调用都长的上限，把「等不到」收敛成可重试的失败。</p>
   */
  static async compactContext(sessionId: string | number): Promise<Result<ContextCompactionResult>> {
    return http.post<unknown, Result<ContextCompactionResult>>(
      `/a/completion/${sessionId}/compact`,
      null,
      { timeout: COMPACT_TIMEOUT_MS },
    );
  }

  static async resume(sessionId: string | number, supplement?: { turnId: string; requestId: string; input: string }): Promise<Result<string>> {
    // 无论是否带补充，后端均只做同步预检并入队异步派发，请求立即返回受理结果。
    return http.post<any, Result<string>>(`/a/completion/${sessionId}/resume`, supplement);
  }

  static async resendCommand(command: ResendCommand, signal?: AbortSignal): Promise<Result<ChatAcceptance>> {
    const response = await authFetch(`${getApiBaseUrl()}/a/completion/resend`, {
      method: 'POST', headers: {Accept: 'application/json'}, body: toResendForm(command), signal,
    });
    if (!response.ok) throw new Error(t('chat.controls.resendFailed'));
    return response.json() as Promise<Result<ChatAcceptance>>;
  }

  /** 空闲时返回轮次 ID，繁忙时返回待发送 ID。 */
  static async acceptCommand(form: ChatCommand, signal?: AbortSignal): Promise<Result<ChatCommandReceipt>> {
    const response = await authFetch(`${getApiBaseUrl()}/a/completion/commands`, {
      method: 'POST',
      headers: {Accept: 'application/json'},
      body: toChatForm(form),
      signal,
    });
    if (!response.ok) {
      throw new Error(t('accept.failed', { status: response.status }));
    }
    return response.json() as Promise<Result<ChatCommandReceipt>>;
  }

  static pendingCommands(sessionId: string): Promise<Result<PendingTaskSnapshot>> {
    return http.get<unknown, Result<PendingTaskSnapshot>>(`/a/completion/${sessionId}/pending`);
  }

  static cancelPendingCommand(sessionId: string, pendingId: string): Promise<Result<void>> {
    return http.delete<unknown, Result<void>>(`/a/completion/${sessionId}/pending/${encodeURIComponent(pendingId)}`);
  }

  /**
   * 立即发送队头：服务端取消本轮执行但**不**暂停队列，队头随后由派发链路发出去。
   *
   * <p>与 {@code stop} 的分界就是「队列要不要跟着停」：手停会暂停队头，队列停摆等用户处理。</p>
   */
  static dispatchPendingCommandNow(sessionId: string): Promise<Result<void>> {
    return http.post<unknown, Result<void>>(`/a/completion/${sessionId}/pending/dispatch`);
  }

  static resumePendingCommands(sessionId: string): Promise<Result<void>> {
    return http.post<unknown, Result<void>>(`/a/completion/${sessionId}/pending/resume`);
  }

  /**
   * 重排队列：请求体是这条会话队列的**全量 id 顺序**。
   *
   * <p>客户端顺序过期（期间被撤销或被派发）会被服务端拒掉，调用方随后回查真实顺序即可 ——
   * 所以这里不做「插到某条之前」的相对位移，省掉一次「目标行刚好没了」的对账。</p>
   */
  static reorderPendingCommands(sessionId: string, ids: string[]): Promise<Result<void>> {
    return http.put<unknown, Result<void>>(`/a/completion/${sessionId}/pending/order`, {ids});
  }

  /** 单条「继续」：只放行这一条，不会顺带放行队列里其它失败任务。 */
  static confirmPendingCommand(sessionId: string, pendingId: string): Promise<Result<void>> {
    return http.post<unknown, Result<void>>(
      `/a/completion/${sessionId}/pending/${encodeURIComponent(pendingId)}/confirm`);
  }

  /**
   * 原地修改一条排队消息（{@code PUT}，multipart）。
   *
   * <p>{@code keepAttachmentIds} 传 `undefined` 表示「附件不动」；传数组表示只保留列出的那些。
   * 这个区分不能省：把「不动」当成「全丢」会直接删掉用户刚传的图。</p>
   *
   * <p>{@code attachmentIds} 是这次编辑新 @ 的会话文档附件，服务端提取正文后追加到正文末尾；
   * 与入队同一条路径，因此编辑态不会出现「文件传上去了、正文里没有」。</p>
   *
   * <p>执行体反过来是必填：空串表示「不指定」，缺字段会被服务端拒绝 ——
   * 静默当成「不改」会让界面上显示的执行体与真正派发出去的执行体不一致。
   * `plan` 是可选布尔，只在本次编辑为 `/plan` 单轮指令时下发 true（缺省 false）。
   * 模型不在此列：本轮用哪个模型由服务端记录解析（Agent 绑定或单例默认模型），
   * 排队期间换默认模型、编辑期间换执行体都不会留下旧快照。</p>
   */
  static updatePendingCommand(sessionId: string, pendingId: string,
                              change: PendingTaskUpdate): Promise<Result<void>> {
    const form = new FormData();
    appendFormValue(form, 'input', change.input);
    if (change.keepAttachmentIds !== undefined) {
      if (change.keepAttachmentIds.length === 0) {
        form.append('keepAttachmentIds', '');
      } else {
        for (const id of change.keepAttachmentIds) form.append('keepAttachmentIds', id);
      }
    }
    for (const id of change.attachmentIds ?? []) form.append('attachmentIds', id);
    for (const image of change.images) form.append('image', image, image.name);
    form.append('agentId', change.agentId === null ? '' : String(change.agentId));
    if (change.plan) form.append('plan', 'true');
    return http.put<unknown, Result<void>>(
      `/a/completion/${sessionId}/pending/${encodeURIComponent(pendingId)}`, form);
  }

  /** 排队附件的懒加载地址（`<img src>` 用，直接返回完整 URL，凭证走查询参数）。 */
  static pendingAttachmentUrl(sessionId: string, pendingId: string, attachmentId: string): string {
    return mediaUrl(`/a/completion/${sessionId}/pending/${encodeURIComponent(pendingId)}`
      + `/attachments/${encodeURIComponent(attachmentId)}`);
  }

  /**
   * 订阅会话级事件流：{@code GET /a/completion/{sessionId}/events}。
   *
   * <p>发送不再自带流，本流是唯一的实时通道：连接建立后服务端立即发一帧命名事件
   * {@code READY}（emitter 先入桶再发帧），此后每 30s 一帧 {@code HEARTBEAT}。
   * 二者是传输层信号、不是框架 {@code AgentEvent}，必须由 {@code SessionEventStream}
   * 在传输层按事件名消费。</p>
   *
   * <p>走原生 {@code fetch}（拿到 {@code response.body} 交给 {@code readSseStream}），
   * 不用 {@code EventSource}：它只支持 GET 且会自行重连，重连时机不可控。</p>
   *
   * <p>不回放历史：只投递挂上之后的事件，切走期间的缺口由会话历史接口对齐。</p>
   */
  static async subscribeSessionEvents(sessionId: string | number, signal?: AbortSignal): Promise<Response> {
    return authFetch(`${getApiBaseUrl()}/a/completion/${sessionId}/events`, {
      method: 'GET',
      headers: {Accept: 'text/event-stream'},
      signal,
    });
  }

  /** 分页获取 Agent 列表 (GET /agent/list?page=1&pageSize=100) */
  static async list(page = 1, pageSize = 100): Promise<Result<PageResult<AgentVO>>> {
    return http.get<any, Result<PageResult<AgentVO>>>(`/agent/list?page=${page}&pageSize=${pageSize}`);
  }

  /** 根据 ID 查询 Agent 详情 (GET /agent/find/{id}) */
  static async findById(id: number | string): Promise<Result<AgentVO>> {
    return http.get<any, Result<AgentVO>>(`/agent/find/${id}`);
  }

  /** 内置默认智能体 (GET /agent/default)：未指定执行体时由它执行，也是全局权限档位的归属记录 */
  static async defaultAgent(): Promise<Result<AgentVO>> {
    return http.get<any, Result<AgentVO>>('/agent/default');
  }

  /** 创建 Agent (POST /agent/add)，回传新建记录（含标识）：前端据此选中刚建的那一条 */
  static async add(data: CreateAgentRequest): Promise<Result<AgentVO>> {
    return http.post<any, Result<AgentVO>>('/agent/add', data);
  }

  /** 更新 Agent (POST /agent/update) */
  static async update(data: Partial<CreateAgentRequest> & { id: number | string }): Promise<Result<void>> {
    return http.post<any, Result<void>>('/agent/update', data);
  }

  /** 删除 Agent (DELETE /agent/del/{id})；写操作不用 GET，见后端 delById 注释。 */
  static async delById(id: number | string): Promise<Result<void>> {
    return http.delete<any, Result<void>>(`/agent/del/${id}`);
  }

  /** 批量设置基座模型 (POST /agent/batch/model)，返回实际更新条数 */
  static async changeModelBatch(payload: AgentBatchModelRequest): Promise<Result<number>> {
    return http.post<any, Result<number>>('/agent/batch/model', payload);
  }

  /**
   * 批量删除智能体 (POST /agent/batch/del)，返回实际删除条数。
   *
   * <p>任一勾选项不可删（内置 / 通用子代理 / 仍被会话引用）时后端整批拒掉并回 errMsg，
   * 不做部分成功：半删的批次在列表里看不出究竟删掉了谁。</p>
   */
  static async batchDelete(payload: AgentBatchDeleteRequest): Promise<Result<number>> {
    return http.post<any, Result<number>>('/agent/batch/del', payload);
  }
}
