import {ModelAPI} from './model';
import {isImageModel} from '../utils/modelCapabilities';
import {WorkspaceAPI} from './workspace';
import {SessionAPI} from './session';
import {AgentAPI} from './agent';
import {TeamAPI} from './team';
import {ToolCallAPI} from './toolCall';
import {ApiError, classifyResult, resolveUserFacingMessage} from './interceptor';
import {aggregateRecordsByIdentity} from '../utils/session';
import {attachPromptCards} from '../utils/toolCallCard';
import {isOk} from '../utils/api';
import {createLocalId} from '../utils/ids';
import {extractLastSegment} from '../utils/path';
import {t} from '../i18n';
import {extractSubAgentParams, isSubAgentTool, TOOL_CATEGORY} from '../utils/toolMeta';
import {parseTimestampOr} from '../utils/time';
import type {
    AgentVO,
    ChatMessage,
    ChatSession,
    ChatTurn,
    ModelConfig,
    SessionSearchHit,
    SessionSearchHitVO,
    SessionUserMessagePageVO,
    SessionVO,
    SubSessionVO,
    TeamVO,
    ToolCallDecisionReceipt,
    ToolCallVO,
    WorkspaceEnvType,
    WorkspaceRequest,
    WorkspaceVO
} from '../types/chat';
import type {TurnViewVO} from '../types/block';
import type {ChoiceAnswersPayload, ChoiceAnswersReceipt, ToolDecisionPayload} from '../types/toolDecision';

/** 后端列表 / 搜索返回的 SessionVO 统一转为前端侧栏会话元数据实体。 */
function mapSessionVOToChatSession(item: SessionVO): ChatSession {
  // 后端 SessionVO 不含消息正文（正文按需走 /session/{id}/messages），但创建时间与最后活动时间都有：
  // 「多久没动过」只能取 lastActivityTime：updateTime 会被点开未读、置顶顺手刷，拿它显示就是撒谎。
  const createdAt = parseTimestampOr(item.createTime, Date.now());
  return {
    id: String(item.id),
    title: item.name || t('session.newConversation'),
    workspaceId: item.workspaceId ? String(item.workspaceId) : undefined,
    cwd: item.cwd ?? null,
    projectDir: item.projectDir ?? null,
    workDir: item.workDir || item.cwd || undefined,
    // 执行绑定必须随会话下发：侧栏徽标由会话行派生（权限档位是 Agent 记录上的属性，不在这里）
    teamId: item.teamId ?? null,
    executorAgentId: item.executorAgentId ?? null,
    executorAgentName: item.executorAgentName ?? null,
    externalPeerKey: item.externalPeerKey ?? null,
    createdAt,
    lastActivityAt: parseTimestampOr(item.lastActivityTime ?? item.createTime, Date.now()),
    modelId: '',
    activeTools: [],
    runStatus: item.runStatus,
    isRead: item.isRead,
    isPinned: item.isPinned,
    // 列表按 draft_key IS NULL 过滤，正常不会出现草稿；字段仍照 VO 透出，
    // 免得日后草稿进列表时前端把它当普通会话塞进侧栏。
    isDraft: item.isDraft === true,
    renderStatus: item.renderStatus,
    // 侧栏分叉标识的唯一判据（不认名字后缀）
    branchSourceSessionId: item.branchSourceSessionId ?? null,
    source: item.source,
    scheduledTaskId: item.scheduledTaskId ?? null,
    version: item.version,
    lastOutcome: item.lastOutcome,
    messages: []
  };
}

/**
 * fetch* 的判别结果：让调用方能区分「加载失败（可重试）」与「确实为空」。
 *
 * 背景（contract §7）：后端宕机 / 403 / 404 / 500 等此前被 `catch → return []/null` 吞成空数据，
 * 与「本来就没有数据」不可区分，还会把 403 当空数据而掩盖安全事件。现改为显式区分。
 */
export type FetchResult<T> =
  | { ok: true; data: T }
  | { ok: false; error: string };

/** 把加载失败统一转为产品化文案（不直接暴露后端原始 errMsg）。 */
function describeFetchFailure(err: unknown): string {
    if (err instanceof ApiError) {
    switch (err.kind) {
      case 'forbidden':
        return t('error.noPermission');
      case 'notFound':
        return t('error.notFound');
      case 'server':
        return t('error.serverError');
      case 'network':
        return t('error.backendUnreachable');
      default:
        return t('error.loadFailed');
    }
  }
  return t('error.loadFailed');
}

/** 删除/清空这类「用户明确点了一下」的写操作的结果：失败必须带回一句能直接展示的原因。 */
export interface DeleteSessionResult {
  ok: boolean;
  /** `ok=false` 时是面向用户的文案；成功时为空串。 */
  message: string;
}

/**
 * 批量删除会话的结果。
 *
 * <p>比单条多两样东西：删掉的条数、以及**没删掉的 id**。批量里「部分成功」是正常结果
 * （选中集合里有正在执行的会话），调用方必须能按 id 精确收口本地列表 ——
 * 只给一个布尔的话，要么留下已删的幽灵行，要么把没删掉的行凭空抹掉。</p>
 */
export interface BatchDeleteSessionsResult {
  ok: boolean;
  /** 成功删除的根会话条数。 */
  deleted: number;
  /** 未删掉的根会话 id（业务拒绝：仍在执行中）；`ok=false` 时为整个入参。 */
  failedIds: string[];
  /** `ok=false` 时是面向用户的文案；成功时为空串。 */
  message: string;
}

/** 分叉结果：成功必须带回后端建出的会话实体（分支会话 id 只能来自后端）。 */
export type BranchSessionResult =
  | { ok: true; data: SessionVO }
  | { ok: false; message: string };

/** 7. 统一 chatApi 导出，供 UI 层直接调用 */
export const chatApi = {
  /**
   * 提交工具调用决策（v3 JSON 回执，**不建请求级 SSE**）。
   *
   * <p><b>为什么不再建流</b>：恢复期的实时事实全部由会话级 v3 流下发。请求级 SSE 与会话级流
   * 会各渲染一遍同一批事件（子会话思考/正文逐字双写）。回执只承诺「决策已落库 + 恢复处置」，
   * 供调用方控制按钮等待/错误提示；请求失败**不得**擅自改动卡片的业务状态。</p>
   */
  async answerChoices(payload: ChoiceAnswersPayload): Promise<ChoiceAnswersReceipt> {
    return ToolCallAPI.answerChoices(payload);
  },

  async decideToolCall(
    payload: ToolDecisionPayload & { commandId?: string }
  ): Promise<ToolCallDecisionReceipt> {
    return ToolCallAPI.decide({
      conversationId: payload.conversationId,
      toolCallId: payload.toolCallId,
      commandId: payload.commandId ?? createLocalId('cmd-decision'),
      expectedVersion: payload.expectedVersion ?? null,
      action: payload.action,
      text: payload.text ?? '',
      decisionAnswers: payload.decisionAnswers,
    });
  },

  /**
   * 按 toolCallId 拉取聚合工具调用（工具调用详情的权威数据源）。
   * 供 ChatView 的根会话/子会话事件分支使用。
   */
  async fetchToolCall(toolCallId: string): Promise<ToolCallVO | null> {
    return ToolCallAPI.find(toolCallId);
  },

  async suspendGeneration(sessionId: string | number): Promise<void> {
    await AgentAPI.suspend(sessionId);
  },

  async resumeGeneration(sessionId: string | number): Promise<string> {
    const res = await AgentAPI.resume(sessionId);
    if (!isOk(res.code)) {
      throw new Error(res.errMsg || t('session.resumeFailed'));
    }
    return res.data ?? '';
  },

  /** 分页获取 Team 列表 */
  async fetchTeams(page = 1, pageSize = 50): Promise<FetchResult<TeamVO[]>> {
    try {
      const res = await TeamAPI.list(page, pageSize);
      if (isOk(res.code)) {
        return { ok: true, data: res.data?.records ?? [] };
      }
      return { ok: false, error: describeFetchFailure(classifyResult(res)) };
    } catch (err) {
      console.error('Failed to fetch teams from server:', err);
      return { ok: false, error: describeFetchFailure(err) };
    }
  },
  async fetchModels(): Promise<FetchResult<ModelConfig[]>> {
    try {
      // 聚合接口一次带出「提供商 → 模型」，上拉框按 provider 分组；选中值仍是 model id。
      const res = await ModelAPI.catalog();
      if (isOk(res.code)) {
        const groups = res.data ?? [];
        const models: ModelConfig[] = [];
        for (const group of groups) {
          for (const item of group.models ?? []) {
            if (isImageModel(item)) continue;
            models.push({
              id: item.id as string | number,
              name: item.modelName || t('session.modelFallback', { id: item.id ?? '' }),
              modelName: item.modelName,
              description: item.baseUrl ? t('session.interfaceDesc', { url: item.baseUrl }) : t('session.builtinModel'),
              baseUrl: item.baseUrl ?? undefined,
              apiKey: item.apiKey,
              providerConfigId: group.providerConfigId ?? null,
              providerName: group.providerName ?? null,
              providerIcon: group.providerIcon ?? null,
            });
          }
        }
        return { ok: true, data: models };
      }
      return { ok: false, error: describeFetchFailure(classifyResult(res)) };
    } catch (err) {
      console.error('Failed to fetch models from server:', err);
      return { ok: false, error: describeFetchFailure(err) };
    }
  },

  async fetchWorkspaces(): Promise<FetchResult<WorkspaceVO[]>> {
    try {
      const res = await WorkspaceAPI.list(1, 100);
      if (isOk(res.code)) {
        return { ok: true, data: res.data?.records ?? [] };
      }
      return { ok: false, error: describeFetchFailure(classifyResult(res)) };
    } catch (err) {
      console.warn('Failed to fetch workspaces:', err);
      return { ok: false, error: describeFetchFailure(err) };
    }
  },

  /**
   * 新建工作空间。
   *
   * @param envType 当前环境类型（来自 {@code user_configs.type}）——
   *   沙箱下 workDir 是容器内路径，本地才是宿主机目录。不传时按沙箱推导。
   */
  async createWorkspace(data: WorkspaceRequest, envType: WorkspaceEnvType = 'SAND_BOX'): Promise<WorkspaceVO | null> {
    try {
      const res = await WorkspaceAPI.add(data);
      if (isOk(res.code)) {
        if (res.data) {
          try {
            const detail = await WorkspaceAPI.findById(res.data);
            if (isOk(detail.code) && detail.data) {
              return detail.data;
            }
          } catch (err) {
            console.warn('[createWorkspace] 查询工作空间详情失败，回落本地组装:', err);
          }
        }
        // 后端未返回 id 时不再伪造 `ws-<时间戳>`：伪造 id 会让后续请求全部打在不存在的工作空间上
        if (res.data === null || res.data === undefined) {
          console.error('[createWorkspace] 后端未返回工作空间 id，无法组装本地数据');
          return null;
        }
        const hostDir = data.hostDir || '';
        const folderName = extractLastSegment(hostDir);
        const derivedName = data.name || folderName || t('session.workspace');
        // 契约 §5：WorkspaceVO 不含 type（环境类型来源是 user_configs）；此处仅据其推导 workDir。
        return {
          id: res.data,
          name: derivedName,
          workDir: envType === 'LOCAL' ? hostDir : (folderName ? `/${folderName}` : '/workspace'),
          hostDir: hostDir
        };
      }
      throw new Error(res.errMsg || t('session.createWorkspaceFailed'));
    } catch (err) {
      console.error('Failed to create workspace:', err);
      throw err;
    }
  },

  /**
   * 删除工作区。
   *
   * <p><b>失败必须带回原因</b>：后端会级联删除该工作区下的全部会话，其间可能被业务规则拒绝
   * （例如会话仍在执行 / 挂起待审批）。只返回 false 的话，前端调用方除了把列表原样留着什么也做不了，
   * 用户看到的就是「点了删除，毫无反应」—— 分不清是没点中、后端挂了，还是被拦下了。</p>
   */
  async deleteWorkspace(id: number | string): Promise<{ ok: boolean; message: string }> {
    try {
      const res = await WorkspaceAPI.del(id);
      if (isOk(res.code)) return { ok: true, message: '' };
      const failure = classifyResult(res);
      return {
        ok: false,
        message: failure
          ? resolveUserFacingMessage(failure, t('chat.view.deleteWorkspaceFailed'))
          : t('chat.view.deleteWorkspaceFailed')
      };
    } catch (err) {
      console.error('Failed to delete workspace:', err);
      return { ok: false, message: resolveUserFacingMessage(err, t('chat.view.deleteWorkspaceFailed')) };
    }
  },

  async fetchSessions(): Promise<FetchResult<ChatSession[]>> {
    try {
      const res = await SessionAPI.list(1, 100);
      if (isOk(res.code)) {
        const records = res.data?.records ?? [];
        return {
          ok: true,
          data: records.map((item: SessionVO) => mapSessionVOToChatSession(item))
        };
      }
      return { ok: false, error: describeFetchFailure(classifyResult(res)) };
    } catch (err) {
      console.error('Failed to fetch sessions from server:', err);
      return { ok: false, error: describeFetchFailure(err) };
    }
  },

  /**
   * 侧栏会话搜索：按「标题 > 纯用户消息并集」返回命中会话与消息定位 ID。
   */
  async searchSessions(
    query: string,
    limit = 50,
    signal?: AbortSignal,
  ): Promise<FetchResult<SessionSearchHit[]>> {
    try {
      const res = await SessionAPI.search(query, limit, signal);
      if (isOk(res.code)) {
        const hits: SessionSearchHitVO[] = Array.isArray(res.data) ? res.data : [];
        return {
          ok: true,
          data: hits.map((hit) => ({
            session: mapSessionVOToChatSession(hit.session),
            matchType: hit.matchType,
            matchedMessageIds: Array.isArray(hit.matchedMessageIds)
              ? hit.matchedMessageIds.map(String)
              : [],
          })),
        };
      }
      return { ok: false, error: describeFetchFailure(classifyResult(res)) };
    } catch (err) {
      // axios 拦截器会把 CanceledError 归一为 ApiError('network')，直接以调用方 signal.aborted 判取消，避免控制台打印误导日志。
      if (signal?.aborted) {
        throw err;
      }
      const errLike = err as { code?: string; name?: string } | null;
      if (errLike?.code === 'ERR_CANCELED' || errLike?.name === 'CanceledError' || errLike?.name === 'AbortError') {
        throw err;
      }
      console.error('Failed to search sessions:', err);
      return { ok: false, error: describeFetchFailure(err) };
    }
  },

  /**
   * 分页拉取单会话内的完整用户消息历史（用于消息区右侧刻度轨道大纲）。
   */
  async fetchSessionUserMessages(
    sessionId: string | number,
    cursor?: string | null,
    size = 30,
    signal?: AbortSignal,
  ): Promise<FetchResult<SessionUserMessagePageVO>> {
    try {
      const res = await SessionAPI.userMessages(sessionId, cursor, size, signal);
      if (isOk(res.code) && res.data) {
        return {
          ok: true,
          data: {
            records: Array.isArray(res.data.records) ? res.data.records : [],
            nextCursor: res.data.nextCursor ?? null,
            hasMore: Boolean(res.data.hasMore),
            total: Number(res.data.total ?? 0),
          },
        };
      }
      return { ok: false, error: describeFetchFailure(classifyResult(res)) };
    } catch (err) {
      if (signal?.aborted) {
        throw err;
      }
      const errLike = err as { code?: string; name?: string } | null;
      if (errLike?.code === 'ERR_CANCELED' || errLike?.name === 'CanceledError' || errLike?.name === 'AbortError') {
        throw err;
      }
      console.error('Failed to fetch session user messages:', err);
      return { ok: false, error: describeFetchFailure(err) };
    }
  },

  /**
   * 按 ID 查询单个会话元数据
   * 对应后端 @GetMapping("/{id}")
   */
  async fetchSessionMeta(id: string | number): Promise<FetchResult<SessionVO>> {
    try {
      const res = await SessionAPI.findById(id);
      if (isOk(res.code) && res.data) {
        return { ok: true, data: res.data };
      }
      if (isOk(res.code)) {
        // code 成功但无数据：按「查不到」处理（区别于请求失败）
        return { ok: false, error: t('session.noSession') };
      }
      return { ok: false, error: describeFetchFailure(classifyResult(res)) };
    } catch (err) {
      console.error(`Failed to fetch session meta for ${id}:`, err);
      return { ok: false, error: describeFetchFailure(err) };
    }
  },

  /**
   * 按游标分页拉取会话消息历史
   * 对应后端 @GetMapping("/{id}/messages")
   *
   * <p><b>本页的 {@code messages} 只是「仅本页记录」的派生视图，仅当调用方确实只加载一页时才可用。</b>
   * 多页入口必须自行累积 {@code turnViews}，再用 {@link aggregateRecordsByIdentity} 一次性投影。</p>
   *
   * <p>返回值除 messages 外还透出本页的 turns 摘要字典（键 = turnId）：每条消息的
   * turnId 已落到 ChatMessage 上，调用方据此把 token / 模型 / 耗时 / 状态绑定到回答组。</p>
   *
   * <p>同时透出本页的 {@code turnViews} 块视图字典（键 = turnId）：多页入口必须
   * **逐页累计**再一并传入 {@link aggregateRecordsByIdentity}，否则跨页的同一轮
   * 会被拆成两条气泡。</p>
   *
   * <p>{@code promptCards} 是后端唯一下发的消息级数据：只有 PROMISE 审批卡，
   * 其余内容全部在 turnViews 的块视图里，历史响应不再带消息行。</p>
   */
  async fetchSessionMessages(
    id: string | number,
    cursor?: string | null,
    size = 50
  ): Promise<FetchResult<{
    promptCards: ToolCallVO[];
    messages: ChatMessage[];
    turns: Record<string, ChatTurn>;
    turnViews: Record<string, TurnViewVO>;
    nextCursor: string | null;
    hasMore: boolean;
  }>> {
    try {
      const res = await SessionAPI.messages(id, cursor, size);
      if (isOk(res.code) && res.data) {
        const page = res.data;
        // 单页入口（首屏详情、子会话抽屉）直接可用 messages；多页入口用累积的 turnViews 自聚合。
        const pageTurnViews = page.turnViews ?? {};
        const promptCards = page.promptCards ?? [];
        const parsedMsgs = aggregateRecordsByIdentity(String(id), pageTurnViews);
        attachPromptCards(parsedMsgs, promptCards);
        return {
          ok: true,
          data: {
            promptCards,
            messages: parsedMsgs,
            // 无轮次时后端返回 {} 或缺失 —— 统一归一为 {}，调用方按「无摘要」处理（≠ 用量为 0）
            turns: page.turns ?? {},
            turnViews: pageTurnViews,
            nextCursor: page.nextCursor ?? null,
            hasMore: Boolean(page.hasMore)
          }
        };
      }
      if (isOk(res.code)) {
        // code 成功但无 data：按空页处理（不是失败）
        return { ok: true, data: { promptCards: [], messages: [], turns: {}, turnViews: {}, nextCursor: null, hasMore: false } };
      }
      return { ok: false, error: describeFetchFailure(classifyResult(res)) };
    } catch (err) {
      console.error(`Failed to fetch session messages for ${id}:`, err);
      return { ok: false, error: describeFetchFailure(err) };
    }
  },

  /** 分页获取 Agent 角色列表 */
  async fetchAgents(page = 1, pageSize = 100): Promise<FetchResult<AgentVO[]>> {
    try {
      const res = await AgentAPI.list(page, pageSize);
      if (isOk(res.code)) {
        return { ok: true, data: res.data?.records ?? [] };
      }
      return { ok: false, error: describeFetchFailure(classifyResult(res)) };
    } catch (err) {
      console.error('Failed to fetch agents from server:', err);
      return { ok: false, error: describeFetchFailure(err) };
    }
  },

  /**
   * 会话树：一次拿到根会话与其下全部子会话（平铺列表）。
   * 前端按 id === rootSessionId 判定哪条是根会话，其余为子会话。
   */
  async fetchSessionTree(id: string | number): Promise<FetchResult<{
    rootSessionId: string | number | null;
    root: SessionVO | null;
    subSessions: SubSessionVO[];
  }>> {
    try {
      const res = await SessionAPI.tree(id);
      if (isOk(res.code) && res.data?.sessions) {
        const rootId = String(res.data.rootSessionId);
        const sessions = res.data.sessions || [];
        return {
          ok: true,
          data: {
            rootSessionId: res.data.rootSessionId,
            root: sessions.find(s => String(s.id) === rootId) || null,
            subSessions: sessions.filter(s => String(s.id) !== rootId)
          }
        };
      }
      if (isOk(res.code)) {
        return { ok: false, error: t('session.incompleteTree') };
      }
      return { ok: false, error: describeFetchFailure(classifyResult(res)) };
    } catch (err) {
      console.error(`Failed to fetch session tree for ${id}:`, err);
      return { ok: false, error: describeFetchFailure(err) };
    }
  },

  /**
   * 获取会话详情并加载历史消息：
   * 并发发起请求：
   * 1. tree 获取会话元数据（Token 消耗、工作空间等）+ 当前会话委派产生的子会话列表
   * 2. messages 游标分页拉取首屏历史消息（最新的一页）
   * 3. agents 用于补全子会话的 Agent 名称
   */
  async fetchSessionDetail(id: string | number): Promise<FetchResult<ChatSession>> {
    try {
      const [treeRes, pageRes, agentsRes] = await Promise.all([
        this.fetchSessionTree(id),
        this.fetchSessionMessages(id, null, 50),
        this.fetchAgents(1, 100)
      ]);
      // 任一子请求失败即整体失败，让调用方展示可重试的失败态（而非静默空会话）
      if (!treeRes.ok) return treeRes;
      if (!pageRes.ok) return pageRes;
      if (!agentsRes.ok) return agentsRes;

      const tree = treeRes.data;
      const pageResult = pageRes.data;
      const agents = agentsRes.data;
      const meta = tree.root;
      const rawSubSessions = tree.subSessions;

      const agentMap = new Map<string, AgentVO>();
      agents.forEach(a => {
        if (a && a.id !== undefined) agentMap.set(String(a.id), a);
      });

      const enrichedSubSessions: SubSessionVO[] = rawSubSessions.map(sub => {
        const agent = sub.agentId !== undefined ? agentMap.get(String(sub.agentId)) : undefined;
        return {
          ...sub,
          agentName: sub.agentName || agent?.name,
          agentDescription: agent?.description
          // 不再硬编码 status: 'success' —— 后端未下发执行状态时如实留空，由 UI 决定展示形式
        };
      });

      const messages = pageResult.messages;

      // 关联消息中的 call_sub_agent toolCalls 与子会话元数据
      for (const msg of messages) {
        if (!msg.toolCalls || msg.toolCalls.length === 0) continue;
        for (const tc of msg.toolCalls) {
          if (!isSubAgentTool(tc.toolName, tc.category)) continue;

          tc.category = TOOL_CATEGORY.SUB_AGENT;
          const params = extractSubAgentParams(tc);

          if (params.agentName) {
            tc.subAgentName = params.agentName;
          }
          if (params.agentId) {
            tc.subAgentId = params.agentId;
            const agent = agentMap.get(String(params.agentId));
            if (!tc.subAgentName) {
              tc.subAgentName = agent?.name || `Agent #${params.agentId}`;
            }
          }
          if (params.task) {
            tc.subTask = params.task;
            tc.description = params.task;
          }
          // 只接受明确的 sessionId 关联；同一 Agent 可被多次委派，不能按 agentId 猜测。
          if (params.subSessionId !== undefined && params.subSessionId !== null) {
            const matchedSub = enrichedSubSessions.find(s => String(s.id) === String(params.subSessionId));
            if (matchedSub) {
              tc.subSessionId = matchedSub.id;
              if (matchedSub.agentName && (!tc.subAgentName || tc.subAgentName.startsWith('Agent #'))) {
                tc.subAgentName = matchedSub.agentName;
              }
            }
          }
        }
      }

      // 注意：不再把「会话累计 Token」回填到最后一条回答气泡上。
      // 会话累计用量只在会话级位置展示；回答气泡的用量/耗时一律来自该轮次自身的 turns 摘要，
      // 否则同一份累计值会被挂到某一条回答上，刷新/分页后错位且掩盖了「本轮次未采集」的事实。

      return {
        ok: true,
        data: {
          id: String(id),
          title: meta?.name || t('session.conversation'),
          createdAt: parseTimestampOr(meta?.createTime, Date.now()),
          // 列表、详情与会话树共用 SessionVO：时长口径取最后活动时间
          lastActivityAt: parseTimestampOr(meta?.lastActivityTime ?? meta?.createTime, Date.now()),
          modelId: '',
          activeTools: [],
          workspaceId: meta?.workspaceId !== undefined && meta?.workspaceId !== null ? String(meta.workspaceId) : undefined,
          cwd: meta?.cwd ?? null,
          projectDir: meta?.projectDir ?? null,
          workDir: meta?.workDir ?? meta?.cwd ?? undefined,
          // 会话级团队绑定必须透出：切回该会话时输入区据此恢复团队下拉选中项，
          // 漏传即表现为「重新加载会话后团队变未指定」。后端序列化为字符串，统一归一 null。
          teamId: meta?.teamId ?? null,
          executorAgentId: meta?.executorAgentId ?? null,
          executorAgentName: meta?.executorAgentName ?? null,
          externalPeerKey: meta?.externalPeerKey ?? null,
          agentId: meta?.agentId,
          rootSessionId: meta?.rootSessionId,
          source: meta?.source,
          scheduledTaskId: meta?.scheduledTaskId ?? null,
          branchSourceSessionId: meta?.branchSourceSessionId ?? null,
          runStatus: meta?.runStatus,
          isRead: meta?.isRead,
          isPinned: meta?.isPinned,
          // 必须布尔化：这份详情会 `{...previous, ...detail}` 盖到本地实体上，
          // 写成 `meta?.isDraft` 的话「后端没带这个字段」会把草稿会话的 true 盖成 undefined，
          // 顶栏的项目切换下拉随之消失（canChangeWorkspace 就是读它）。
          isDraft: meta?.isDraft === true,
          renderStatus: meta?.renderStatus,
          version: meta?.version,
          lastOutcome: meta?.lastOutcome,
          subSessions: enrichedSubSessions,
          messages: messages,
          // 上下文用量快照（root 来自 tree.root 的会话表快照）：供指示器在无事件空窗展示
          contextTokenCount: meta?.contextTokenCount ?? null,
          contextMaxTokens: meta?.contextMaxTokens ?? null,
          contextRatio: meta?.contextRatio ?? null,
          // 首屏轮次摘要表：回答组的 token/模型/耗时/状态来源
          turns: pageResult.turns,
          // 首屏块视图表：翻页 / 对账重新聚合时必须一并传入（见 ChatSession.turnViews）
          turnViews: pageResult.turnViews,
          // 版本表起点：实时快照与后续翻页共用同一张表，缺表会让旧帧重新被接受
          hasMoreMessages: pageResult.hasMore,
          nextMessageCursor: pageResult.nextCursor
        }
      };
    } catch (err) {
      console.error(`Failed to fetch session detail for ${id}:`, err);
      return { ok: false, error: describeFetchFailure(err) };
    }
  },

  /**
   * 删除会话。
   *
   * <p>失败时**必须带回原因**：一句笼统的「删除失败」会让用户对着一个删不掉的行反复点，
   * 排障时也看不出到底是「仍在执行」还是「后端挂了」。</p>
   *
   * @returns `ok=false` 时 `message` 是可直接展示给用户的文案
   */
  async deleteSession(id: string): Promise<DeleteSessionResult> {
    try {
      const res = await SessionAPI.del(id);
      const failure = classifyResult(res);
      if (!failure) return { ok: true, message: '' };
      return { ok: false, message: resolveUserFacingMessage(failure, t('chat.view.deleteSessionFailed')) };
    } catch (err) {
      console.error(`删除会话失败: id=${id}`, err);
      return { ok: false, message: resolveUserFacingMessage(err, t('chat.view.deleteSessionFailed')) };
    }
  },

  /**
   * 批量删除会话树（侧栏「批量操作」）。
   *
   * <p>与单条删除共用同一份后端口径（逐条整树删除 + 执行闸门），差别只在「部分失败」：
   * 没删掉的那些 id 原样带回来，由调用方决定界面怎么收口。</p>
   *
   * @returns `ok=true` 时 `failedIds` 可能仍非空（那几条被业务拒绝）
   */
  async batchDeleteSessions(ids: string[]): Promise<BatchDeleteSessionsResult> {
    if (ids.length === 0) return { ok: true, deleted: 0, failedIds: [], message: '' };
    try {
      const res = await SessionAPI.batchDelete(ids);
      const failure = classifyResult(res);
      if (!failure) {
        return {
          ok: true,
          deleted: typeof res.data?.deleted === 'number' ? res.data.deleted : 0,
          failedIds: res.data?.failedIds ?? [],
          message: ''
        };
      }
      // 整批都没落地（超时/服务不可达/参数错误）：一个都别从界面拿掉
      return { ok: false, deleted: 0, failedIds: [...ids], message: resolveUserFacingMessage(failure, t('chat.view.deleteSessionFailed')) };
    } catch (err) {
      console.error('批量删除会话失败', err);
      return { ok: false, deleted: 0, failedIds: [...ids], message: resolveUserFacingMessage(err, t('chat.view.deleteSessionFailed')) };
    }
  },

  /**
   * 清空全部会话。
   *
   * @returns `ok=false` 时 `message` 是可直接展示给用户的文案
   */
  async clearSessions(): Promise<{ ok: boolean; count: number; message: string }> {
    try {
      const res = await SessionAPI.clear();
      const failure = classifyResult(res);
      if (failure) {
        return { ok: false, count: 0, message: resolveUserFacingMessage(failure, t('chat.view.deleteSessionFailed')) };
      }
      return { ok: true, count: typeof res.data === 'number' ? res.data : 0, message: '' };
    } catch (err) {
      console.error('清空会话失败', err);
      return { ok: false, count: 0, message: resolveUserFacingMessage(err, t('chat.view.deleteSessionFailed')) };
    }
  },

  async renameSession(id: string, name: string): Promise<boolean> {
    try {
      const res = await SessionAPI.update(id, name);
      return isOk(res.code);
    } catch {
      return false;
    }
  },

  /**
   * 置顶 / 取消置顶。
   *
   * <p>成功即代表后端权威状态已变更；返回的 SessionVO 只用于取回 version，
   * 列表次序**不在这里重排** —— 那是后端 ORDER BY 的职责（见 refreshSessionList）。</p>
   */
  async toggleSessionPin(id: string, pinned: boolean): Promise<boolean> {
    try {
      const res = await SessionAPI.setPinned(id, pinned);
      return isOk(res.code);
    } catch {
      return false;
    }
  },

  /**
   * 会话分叉：返回新建会话的权威实体，失败给出可直接展示的业务文案。
   *
   * <p>不返回布尔：调用方必须拿到新会话 id 才能切过去，凭空造一个 id 属于伪造权威事实。</p>
   */
  async branchSession(sessionId: string, turnId: string): Promise<BranchSessionResult> {
    try {
      const res = await SessionAPI.branch(sessionId, turnId);
      if (isOk(res.code) && res.data) {
        return { ok: true, data: res.data };
      }
      if (isOk(res.code)) {
        return { ok: false, message: t('chat.branch.failed') };
      }
      return { ok: false, message: describeFetchFailure(classifyResult(res)) };
    } catch (err) {
      console.error(`Failed to branch session ${sessionId} at turn ${turnId}:`, err);
      return { ok: false, message: describeFetchFailure(err) };
    }
  },
};
