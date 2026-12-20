/**
 * ACP v1 stdio 桥接器（基于官方 @agentclientprotocol/sdk）：
 * - 协议帧、initialize 顺序、参数校验由 SDK 负责，本文件只做 LingXi 会话接口 ↔ ACP 标准形状的映射
 * - stdout 严格只输出合法 JSON-RPC 帧，所有日志与错误一律走 stderr
 * - 业务状态与审批乐观锁全部留在 Spring Boot 后端 `/sessions`
 */
import { randomUUID } from 'node:crypto';
import { isAbsolute, resolve } from 'node:path';
import { Readable, Writable } from 'node:stream';
import { agent, ndJsonStream, PROTOCOL_VERSION, RequestError, type AgentApp, type AgentContext } from '@agentclientprotocol/sdk';
import type {
  ContentBlock as AcpContentBlock,
  CreateElicitationRequest,
  ElicitationSchema,
  InitializeResponse,
  LoadSessionResponse,
  NewSessionResponse,
  PermissionOption,
  PromptResponse,
  RequestPermissionRequest,
  ResumeSessionResponse,
  SessionConfigOption,
  SessionModeState,
  SessionUpdate,
  SetSessionTitleResponse,
  StopReason,
  ToolCallStatus,
  ToolKind,
} from '@agentclientprotocol/sdk';
import type {
  AcpHistoryTurn,
  LingXiClient,
  SessionSnapshot,
  StreamEnvelope,
  StreamEvent,
  ToolCallContent,
  ToolCallLocation,
} from './client.js';

const MODE_LABELS: Record<string, string> = { AUTO: 'Auto', PLAN: 'Plan', ASK: 'Ask' };
const CONFIG_MODE = 'mode';
/** ACP configId → LingXi 会话配置补丁字段；补丁里 null 表示保持不变。 */
const PATCH_FIELDS: Record<string, 'mode' | 'modelId' | 'permissionMode'> = {
  [CONFIG_MODE]: 'mode',
  modelId: 'modelId',
  permissionMode: 'permissionMode',
};
const ALLOW_OPTION_ID = 'allow-once';
const REJECT_OPTION_ID = 'reject-once';
const PERMISSION_OPTIONS: PermissionOption[] = [
  { optionId: ALLOW_OPTION_ID, name: '允许本次', kind: 'allow_once' },
  { optionId: REJECT_OPTION_ID, name: '拒绝', kind: 'reject_once' },
];
const STOP_REASONS = new Set<StopReason>(['end_turn', 'max_tokens', 'max_turn_requests', 'refusal', 'cancelled']);
const TOOL_KINDS = new Set<ToolKind>(['read', 'edit', 'delete', 'move', 'search', 'execute', 'think', 'fetch', 'switch_mode', 'other']);
const TOOL_STATUSES: Record<string, ToolCallStatus> = {
  preparing: 'pending',
  running: 'in_progress',
  completed: 'completed',
  failed: 'failed',
};
/** 轮次快照块类型 → ACP 分片：与历史回放里的 TextBlock / ThinkingBlock 一一对应。 */
const BLOCK_CHUNK_KINDS: Record<string, 'agent_message_chunk' | 'agent_thought_chunk'> = {
  TEXT: 'agent_message_chunk',
  THINKING: 'agent_thought_chunk',
};
const SNAPSHOT_COMPLETED = 'COMPLETED';

type PermissionRequestEvent = Extract<StreamEvent, { type: 'permission_request' }>;
type ElicitationRequestEvent = Extract<StreamEvent, { type: 'elicitation_request' }>;
type ExtensionEvent = Extract<StreamEvent, { type: 'lx.extension' }>;

/** 轮次快照的块（与历史回放同一份 TurnViewVO 投影）：只认会出正文与思考的两种。 */
interface TurnSnapshotBlock {
  type?: string;
  blockId?: string | null;
  responseId?: string | null;
  text?: string | null;
}

interface TurnSnapshotView {
  status?: string;
  blocks?: TurnSnapshotBlock[];
}

function log(message: string): void {
  process.stderr.write(`[lx-acp] ${message}\n`);
}

function messageOf(err: unknown): string {
  return err instanceof Error ? err.message : String(err);
}

function toSessionModes(snapshot: SessionSnapshot): SessionModeState {
  return {
    currentModeId: snapshot.currentMode,
    availableModes: snapshot.availableModes.map((mode) => ({ id: mode, name: MODE_LABELS[mode] ?? mode })),
  };
}

/** LingXi 快照的 configOptions 补齐 ACP 要求的 `type` 与 mode 选项，自定义类目加 `_` 前缀避开保留字。 */
function toConfigOptions(snapshot: SessionSnapshot): SessionConfigOption[] {
  return [
    {
      id: CONFIG_MODE,
      name: 'Mode',
      category: 'mode',
      type: 'select',
      currentValue: snapshot.currentMode,
      options: snapshot.availableModes.map((mode) => ({ value: mode, name: MODE_LABELS[mode] ?? mode })),
    },
    ...snapshot.configOptions.map((option) => ({
      id: option.id,
      name: option.name,
      category: option.category === 'model' ? 'model' : `_${option.category}`,
      type: 'select' as const,
      currentValue: option.currentValue ?? '',
      options: option.options.map((value) => ({
        value: value.value,
        name: value.name,
        description: value.description ?? null,
      })),
    })),
  ];
}

function toToolKind(kind?: string | null): ToolKind | undefined {
  if (!kind) return undefined;
  return TOOL_KINDS.has(kind as ToolKind) ? (kind as ToolKind) : 'other';
}

function toToolStatus(status?: string | null): ToolCallStatus | undefined {
  return status ? TOOL_STATUSES[status] : undefined;
}

/** ACP prompt 内容块折算成 LingXi 后端的 text / image 块。 */
function toLingXiPrompt(blocks: AcpContentBlock[]): Array<{ type: 'text'; text: string } | { type: 'image'; data?: string; mimeType?: string; uri?: string }> {
  const result: Array<{ type: 'text'; text: string } | { type: 'image'; data?: string; mimeType?: string; uri?: string }> = [];
  for (const block of blocks) {
    switch (block.type) {
      case 'text':
        result.push({ type: 'text', text: block.text });
        break;
      case 'image':
        result.push({ type: 'image', data: block.data, mimeType: block.mimeType, uri: block.uri ?? undefined });
        break;
      case 'resource_link':
        result.push({ type: 'text', text: `${block.title ?? block.name} (${block.uri})` });
        break;
      case 'resource': {
        const resource = block.resource;
        if ('text' in resource) {
          result.push({ type: 'text', text: resource.text });
          break;
        }
        throw RequestError.invalidParams({ type: block.type }, '不支持二进制资源内容块');
      }
      default:
        throw RequestError.invalidParams({ type: block.type }, `不支持的内容块类型: ${block.type}`);
    }
  }
  return result;
}

/** 卡片载荷里的版本号（乐观锁）；拿不到就交给后端按无版本处理。 */
function versionOf(payload: unknown): number | undefined {
  if (payload && typeof payload === 'object' && 'version' in payload) {
    const version = (payload as { version?: unknown }).version;
    if (typeof version === 'number') return version;
  }
  return undefined;
}

/** 提问卡片里的可选项：载荷字段形态随后端演进，这里只认字符串数组。 */
function choiceOptionsOf(card: unknown): string[] {
  if (card && typeof card === 'object' && 'options' in card) {
    const options = (card as { options?: unknown }).options;
    if (Array.isArray(options)) {
      return options.filter((item): item is string => typeof item === 'string' && item.trim().length > 0);
    }
  }
  return [];
}

function buildElicitationRequest(
  sessionId: string,
  toolCallId: string,
  message: string,
  choices: string[],
): CreateElicitationRequest {
  const schema: ElicitationSchema = choices.length
    ? {
        type: 'object',
        properties: {
          choice: {
            type: 'string',
            title: '选择',
            oneOf: choices.map((choice) => ({ const: choice, title: choice })),
          },
        },
        required: ['choice'],
      }
    : {
        type: 'object',
        properties: { answer: { type: 'string', title: '答复' } },
        required: ['answer'],
      };
  return { mode: 'form', sessionId, toolCallId, message, requestedSchema: schema };
}

export function createAcpAgent(client: LingXiClient): AgentApp {
  interface Subscription {
    controller: AbortController;
    ready: Promise<void>;
  }

  const subscriptions = new Map<string, Subscription>();
  const pendingTurns = new Map<string, { resolve: (response: PromptResponse) => void; reject: (err: Error) => void }>();
  /** 会话绝对工作目录：locations / diff 里的相对路径要按它归一成绝对路径。 */
  const sessionCwd = new Map<string, string>();
  /** 已发出的正文/思考块标识（分片与快照补发共用），同一响应不重复出字。 */
  const emittedChunks = new Map<string, Set<string>>();
  let connectionCtx: AgentContext | undefined;
  let elicitationFormSupported = false;

  const settlePendingError = (sessionId: string, reason: string): void => {
    const pending = pendingTurns.get(sessionId);
    if (pending) {
      pendingTurns.delete(sessionId);
      pending.reject(RequestError.internalError({ sessionId }, reason));
    }
  };

  const notifyUpdate = async (sessionId: string, update: SessionUpdate, lingxi: Record<string, unknown>): Promise<void> => {
    if (!connectionCtx) return;
    try {
      await connectionCtx.notify('session/update', {
        sessionId,
        update,
        // LingXi 未映射到标准字段的原始信息放扩展字段，客户端可忽略，也不丢信息。
        _meta: { lingxi },
      });
    } catch (err) {
      log(`session/update 发送失败: ${messageOf(err)}`);
    }
  };

  /** 实时帧的扩展载荷：原始事件与序号。 */
  const liveMeta = (envelope: StreamEnvelope): Record<string, unknown> => ({
    seq: envelope.seq,
    turnId: envelope.turnId ?? null,
    timestamp: envelope.timestamp,
    event: envelope.event,
  });

  const rememberCwd = (sessionId: string, cwd?: string | null): void => {
    if (cwd) sessionCwd.set(sessionId, cwd);
  };

  /** 相对路径按会话 cwd 归一；没拿到 cwd 就原样给出，不猜绝对路径。 */
  const absolutePath = (sessionId: string, target: string): string => {
    if (isAbsolute(target)) return target;
    const cwd = sessionCwd.get(sessionId);
    return cwd ? resolve(cwd, target) : target;
  };

  const toLocations = (sessionId: string, evt: StreamEvent & { type: 'tool_call' }): ToolCallLocation[] =>
    (evt.locations ?? []).map((location) => ({
      path: absolutePath(sessionId, location.path),
      line: location.line ?? null,
    }));

  const toContents = (sessionId: string, evt: StreamEvent & { type: 'tool_call' }): ToolCallContent[] =>
    (evt.content ?? []).map((item) => ({ ...item, path: absolutePath(sessionId, item.path) }));

  /**
   * 事件 → ACP session/update。实时 SSE 与 session/load 的历史回放共用这一份映射：
   * 两边同形，客户端不需要为「刚发生」和「回放」维护两套对账逻辑。
   */
  const sessionUpdateOf = (sessionId: string, evt: StreamEvent): SessionUpdate | null => {
    switch (evt.type) {
      case 'user_message_chunk':
        return {
          sessionUpdate: 'user_message_chunk',
          messageId: evt.messageId ?? null,
          content: { type: 'text', text: evt.text ?? '' },
        };
      case 'agent_message_chunk':
        return {
          sessionUpdate: 'agent_message_chunk',
          messageId: evt.messageId ?? null,
          content: { type: 'text', text: evt.text ?? '' },
        };
      case 'agent_thought_chunk':
        return {
          sessionUpdate: 'agent_thought_chunk',
          messageId: evt.messageId ?? null,
          content: { type: 'text', text: evt.text ?? '' },
        };
      case 'tool_call': {
        const locations = toLocations(sessionId, evt);
        const content = toContents(sessionId, evt);
        return {
          sessionUpdate: 'tool_call',
          toolCallId: evt.toolCallId ?? '',
          title: evt.name ?? 'tool',
          name: evt.name ?? null,
          kind: toToolKind(evt.kind),
          status: toToolStatus(evt.status),
          rawInput: evt.input,
          ...(locations.length ? { locations } : {}),
          ...(content.length ? { content } : {}),
        };
      }
      case 'tool_call_update':
        return {
          sessionUpdate: 'tool_call_update',
          toolCallId: evt.toolCallId ?? '',
          status: toToolStatus(evt.status) ?? null,
          rawOutput: evt.output,
        };
      case 'usage_update':
        // 上下文窗口占用：used/size 直接来自后端 ContextUsageMetric 的 tokenCount/maxTokens。
        return { sessionUpdate: 'usage_update', used: evt.used, size: evt.size };
      default:
        return null;
    }
  };

  const channelKey = (sessionUpdate: string, messageId?: string | null): string | null =>
    (messageId ? `${sessionUpdate}:${messageId}` : null);

  const markEmitted = (sessionId: string, key: string | null): void => {
    if (!key) return;
    const existing = emittedChunks.get(sessionId);
    if (existing) {
      existing.add(key);
      return;
    }
    emittedChunks.set(sessionId, new Set([key]));
  };

  /** 首次发出即占位；没有标识的块无从去重，一律放行。 */
  const claimEmission = (sessionId: string, key: string | null): boolean => {
    if (!key) return true;
    if (emittedChunks.get(sessionId)?.has(key)) return false;
    markEmitted(sessionId, key);
    return true;
  };

  /**
   * 轮次结束快照的正文与思考块。
   *
   * <p>非流式配置（设置行 {@code streamChat=false}）下后端不逐片下发正文，只在快照块里给出，
   * 不补这一步 ACP 客户端整轮看不到助手要说的话；已随分片发过的按 responseId 去重，
   * 流式配置下不会重复出字。</p>
   */
  const snapshotBlockUpdates = (sessionId: string, evt: ExtensionEvent): SessionUpdate[] => {
    if (evt.name !== 'lx.turn_snapshot') return [];
    const view = (evt.data as { view?: TurnSnapshotView }).view;
    if (!view || view.status !== SNAPSHOT_COMPLETED || !Array.isArray(view.blocks)) return [];
    const updates: SessionUpdate[] = [];
    for (const block of view.blocks) {
      const kind = BLOCK_CHUNK_KINDS[block.type ?? ''];
      const text = block.text ?? '';
      if (!kind || !text.trim()) continue;
      const messageId = block.responseId ?? block.blockId ?? null;
      if (!claimEmission(sessionId, channelKey(kind, messageId))) continue;
      updates.push({ sessionUpdate: kind, messageId, content: { type: 'text', text } });
    }
    return updates;
  };

  /** 审批卡片 → session/request_permission，客户端的选择回填后端交互决策。 */
  const handlePermissionRequest = async (sessionId: string, evt: PermissionRequestEvent): Promise<void> => {
    const interactionId = evt.interactionId ?? '';
    if (!interactionId || !connectionCtx) {
      log(`permission_request 缺少 interactionId 或无连接上下文，已忽略`);
      return;
    }
    const request: RequestPermissionRequest = {
      sessionId,
      toolCall: { toolCallId: evt.toolCallId ?? interactionId, title: evt.title ?? null },
      options: PERMISSION_OPTIONS,
    };
    let approved = false;
    try {
      const { outcome } = await connectionCtx.request('session/request_permission', request);
      approved = outcome.outcome === 'selected' && outcome.optionId === ALLOW_OPTION_ID;
    } catch (err) {
      log(`session/request_permission 失败: ${messageOf(err)}`);
    }
    await respondInteraction(sessionId, interactionId, approved ? 'APPROVE' : 'REJECT', undefined, evt.payload);
  };

  /** 结构化提问 → elicitation/create（无 elicitation 能力时退回 request_permission 选项）。 */
  const handleElicitationRequest = async (sessionId: string, evt: ElicitationRequestEvent): Promise<void> => {
    const interactionId = evt.interactionId ?? '';
    if (!interactionId || !connectionCtx) {
      log(`elicitation_request 缺少 interactionId 或无连接上下文，已忽略`);
      return;
    }
    const toolCallId = evt.toolCallId ?? interactionId;
    const message = evt.prompt ?? '';
    const choices = choiceOptionsOf(evt.schema);
    let answer: string | undefined;
    try {
      if (elicitationFormSupported) {
        const response = await connectionCtx.request(
          'elicitation/create',
          buildElicitationRequest(sessionId, toolCallId, message, choices),
        );
        if (response.action === 'accept') {
          const content = (response.content ?? {}) as Record<string, unknown>;
          const picked = content.choice ?? content.answer;
          answer = typeof picked === 'string' ? picked.trim() : undefined;
        }
      } else if (choices.length) {
        const response = await connectionCtx.request('session/request_permission', {
          sessionId,
          toolCall: { toolCallId, title: message || null },
          options: choices
            .map((choice, index): PermissionOption => ({ optionId: `choice-${index}`, name: choice, kind: 'allow_once' }))
            .concat(PERMISSION_OPTIONS.filter((option) => option.optionId === REJECT_OPTION_ID)),
        });
        if (response.outcome.outcome === 'selected') {
          const index = Number.parseInt(response.outcome.optionId.replace(/^choice-/, ''), 10);
          answer = Number.isInteger(index) ? choices[index] : undefined;
        }
      } else {
        log('客户端未声明 elicitation.form 能力且卡片没有可选项，提问无法呈现');
        return;
      }
    } catch (err) {
      log(`提问交互失败: ${messageOf(err)}`);
    }
    await respondInteraction(
      sessionId,
      interactionId,
      answer === undefined ? 'REJECT' : 'ANSWER',
      answer,
      evt.schema,
    );
  };

  const respondInteraction = async (
    sessionId: string,
    interactionId: string,
    action: 'APPROVE' | 'REJECT' | 'ANSWER',
    text: string | undefined,
    payload: unknown,
  ): Promise<void> => {
    try {
      await client.respondInteraction(sessionId, interactionId, {
        commandId: randomUUID(),
        action,
        text,
        expectedVersion: versionOf(payload),
      });
    } catch (err) {
      log(`交互决策回填失败 (${interactionId}): ${messageOf(err)}`);
    }
  };

  const handleEnvelope = async (sessionId: string, envelope: StreamEnvelope): Promise<void> => {
    const evt = envelope.event;
    switch (evt.type) {
      case 'lx.extension': {
        for (const update of snapshotBlockUpdates(sessionId, evt)) {
          await notifyUpdate(sessionId, update, liveMeta(envelope));
        }
        return;
      }
      case 'turn_completed': {
        const pending = pendingTurns.get(sessionId);
        if (!pending) return;
        pendingTurns.delete(sessionId);
        const stopReason = evt.stopReason as StopReason;
        if (STOP_REASONS.has(stopReason)) {
          pending.resolve({ stopReason });
        } else {
          pending.reject(RequestError.internalError({ stopReason: evt.stopReason }, evt.errorMessage || '轮次执行失败'));
        }
        return;
      }
      case 'permission_request':
        await handlePermissionRequest(sessionId, evt);
        return;
      case 'elicitation_request':
        await handleElicitationRequest(sessionId, evt);
        return;
      default: {
        const update = sessionUpdateOf(sessionId, evt);
        if (update) {
          if (update.sessionUpdate === 'agent_message_chunk' || update.sessionUpdate === 'agent_thought_chunk') {
            markEmitted(sessionId, channelKey(update.sessionUpdate, update.messageId));
          }
          await notifyUpdate(sessionId, update, liveMeta(envelope));
        }
      }
    }
  };

  const ensureSubscribed = (sessionId: string): Promise<void> => {
    const existing = subscriptions.get(sessionId);
    if (existing) return existing.ready;

    const controller = new AbortController();
    let resolveReady!: () => void;
    let rejectReady!: (err: Error) => void;
    let readySettled = false;

    const ready = new Promise<void>((resolve, reject) => {
      resolveReady = () => {
        if (!readySettled) {
          readySettled = true;
          resolve();
        }
      };
      rejectReady = (err: Error) => {
        if (!readySettled) {
          readySettled = true;
          reject(err);
        }
      };
    });

    const subscription: Subscription = { controller, ready };
    subscriptions.set(sessionId, subscription);

    void client
      .subscribeEvents(
        sessionId,
        (envelope) => {
          void handleEnvelope(sessionId, envelope).catch((err) => log(`事件处理失败: ${messageOf(err)}`));
        },
        controller.signal,
        resolveReady,
      )
      .then(() => {
        if (!controller.signal.aborted) {
          rejectReady(new Error(`SSE stream closed before READY for session ${sessionId}`));
          settlePendingError(sessionId, `SSE stream closed unexpectedly for session ${sessionId}`);
        }
      })
      .catch((err) => {
        if (!controller.signal.aborted) {
          log(`SSE closed for ${sessionId}: ${messageOf(err)}`);
          rejectReady(new Error(messageOf(err)));
          settlePendingError(sessionId, `SSE stream error for session ${sessionId}: ${messageOf(err)}`);
        }
      })
      .finally(() => {
        if (subscriptions.get(sessionId) === subscription) {
          subscriptions.delete(sessionId);
        }
      });

    return ready;
  };

  const releaseSession = (sessionId: string): void => {
    const subscription = subscriptions.get(sessionId);
    if (subscription) {
      subscriptions.delete(sessionId);
      subscription.controller.abort();
    }
    pendingTurns.delete(sessionId);
    sessionCwd.delete(sessionId);
    emittedChunks.delete(sessionId);
  };

  /**
   * session/load 的历史回放：先倒序取全所有游标页，再按轮次与事件正序发。
   *
   * <p>游标指向更早一页（与桌面历史同口径），因此页要反着走；游标不再前进就停，
   * 不拿同一个游标死循环到天荒地老。</p>
   */
  const replayHistory = async (sessionId: string): Promise<void> => {
    const pages: AcpHistoryTurn[][] = [];
    let cursor: string | null | undefined;
    for (;;) {
      const page = await client.listSessionHistory(sessionId, cursor);
      pages.push(page.turns);
      if (!page.hasMore || !page.nextCursor || page.nextCursor === cursor) break;
      cursor = page.nextCursor;
    }
    for (const turns of pages.reverse()) {
      for (const turn of turns) {
        for (const evt of turn.events) {
          const update = sessionUpdateOf(sessionId, evt);
          if (update) {
            await notifyUpdate(sessionId, update, { replay: true, turnId: turn.turnId ?? null });
          }
        }
      }
    }
  };

  /**
   * ACP 要求 close 视同 session/cancel：后端停执行，本地把挂起的 prompt 回成 cancelled 再摘流；
   * 顺序反了（先摘流）会等不到 turn_completed，prompt 请求就永远挂着。
   */
  const closeSession = async (sessionId: string): Promise<void> => {
    const pending = pendingTurns.get(sessionId);
    pendingTurns.delete(sessionId);
    try {
      await client.cancelTurn(sessionId);
    } catch (err) {
      log(`session/close 取消执行失败: ${messageOf(err)}`);
    }
    pending?.resolve({ stopReason: 'cancelled' });
    releaseSession(sessionId);
  };

  const applyConfig = async (
    sessionId: string,
    patch: { mode?: string; modelId?: string; permissionMode?: string },
  ): Promise<SessionSnapshot> => {
    try {
      return await client.patchConfig(sessionId, patch);
    } catch (err) {
      throw RequestError.invalidParams({ sessionId }, messageOf(err));
    }
  };

  return agent()
    .onConnect((connection) => {
      connectionCtx = connection.client;
    })
    .onRequest('initialize', async ({ params }): Promise<InitializeResponse> => {
      elicitationFormSupported = Boolean(params.clientCapabilities?.elicitation?.form);
      return {
        protocolVersion: PROTOCOL_VERSION,
        agentCapabilities: {
          loadSession: true,
          promptCapabilities: { image: true },
          sessionCapabilities: { list: {}, delete: {}, resume: {}, close: {}, title: {} },
        },
        agentInfo: { name: 'LingXi', version: '0.1.0' },
      };
    })
    .onRequest('session/new', async ({ params }): Promise<NewSessionResponse> => {
      const snapshot = await client.createSession({ cwd: params.cwd });
      rememberCwd(snapshot.sessionId, snapshot.cwd ?? params.cwd);
      await ensureSubscribed(snapshot.sessionId);
      return {
        sessionId: snapshot.sessionId,
        modes: toSessionModes(snapshot),
        configOptions: toConfigOptions(snapshot),
      };
    })
    .onRequest('session/load', async ({ params }): Promise<LoadSessionResponse> => {
      const snapshot = await client.loadSession(params.sessionId);
      rememberCwd(snapshot.sessionId, snapshot.cwd ?? params.cwd);
      // ACP：load 负责回放历史，且要在响应之前以 session/update 发出；resume 明确不回放。
      await replayHistory(snapshot.sessionId);
      await ensureSubscribed(snapshot.sessionId);
      return { modes: toSessionModes(snapshot), configOptions: toConfigOptions(snapshot) };
    })
    .onRequest('session/resume', async ({ params }): Promise<ResumeSessionResponse> => {
      // 不重放历史（ACP schema 的 ResumeSessionRequest 明确「不返回 previous messages」），
      // 只回会话当前的模式与配置项。
      const snapshot = await client.loadSession(params.sessionId);
      rememberCwd(snapshot.sessionId, snapshot.cwd ?? params.cwd);
      await ensureSubscribed(snapshot.sessionId);
      return { modes: toSessionModes(snapshot), configOptions: toConfigOptions(snapshot) };
    })
    .onRequest('session/close', async ({ params }) => {
      await closeSession(params.sessionId);
    })
    .onRequest('session/set_title', async ({ params }): Promise<SetSessionTitleResponse> => {
      const title = params.title.trim();
      if (!title) {
        throw RequestError.invalidParams({ sessionId: params.sessionId }, '会话标题不能为空');
      }
      const snapshot = await client.setSessionTitle(params.sessionId, title);
      return { title: snapshot.title ?? title };
    })
    .onRequest('session/list', async ({ params }) => {
      const sessions = await client.listSessions({ cwd: params.cwd ?? undefined });
      return {
        sessions: sessions.map((session) => ({
          sessionId: session.sessionId,
          cwd: session.cwd ?? '',
          title: session.title ?? null,
          updatedAt: session.updatedAt ?? null,
        })),
      };
    })
    .onRequest('session/delete', async ({ params }) => {
      await client.deleteSession(params.sessionId);
      releaseSession(params.sessionId);
    })
    .onRequest('session/set_mode', async ({ params, client: actx }) => {
      const snapshot = await applyConfig(params.sessionId, { mode: params.modeId });
      await actx.notify('session/update', {
        sessionId: params.sessionId,
        update: { sessionUpdate: 'current_mode_update', currentModeId: snapshot.currentMode },
      });
    })
    .onRequest('session/set_config_option', async ({ params }) => {
      const field = PATCH_FIELDS[params.configId];
      if (!field) {
        throw RequestError.invalidParams({ configId: params.configId }, `不支持的配置项: ${params.configId}`);
      }
      if (typeof params.value !== 'string') {
        throw RequestError.invalidParams({ configId: params.configId }, '只支持 select 类型的配置项');
      }
      const snapshot = await applyConfig(params.sessionId, { [field]: params.value });
      return { configOptions: toConfigOptions(snapshot) };
    })
    .onRequest('session/prompt', async ({ params }) => {
      const sessionId = params.sessionId;
      if (pendingTurns.has(sessionId)) {
        throw RequestError.invalidRequest({ sessionId }, '该会话已有一轮对话在执行');
      }
      const prompt = toLingXiPrompt(params.prompt);
      if (!prompt.length) {
        throw RequestError.invalidParams({ sessionId }, 'prompt 不能为空');
      }
      await ensureSubscribed(sessionId);
      return new Promise<PromptResponse>((resolve, reject) => {
        pendingTurns.set(sessionId, { resolve, reject });
        client.sendPrompt(sessionId, { prompt, commandId: randomUUID() }).catch((err) => {
          pendingTurns.delete(sessionId);
          reject(RequestError.internalError({ sessionId }, messageOf(err)));
        });
      });
    })
    .onNotification('session/cancel', async ({ params }) => {
      try {
        await client.cancelTurn(params.sessionId);
      } catch (err) {
        log(`session/cancel 失败: ${messageOf(err)}`);
      }
    });
}

export async function runAcpBridge(client: LingXiClient): Promise<void> {
  const app = createAcpAgent(client);
  const stream = ndJsonStream(
    Writable.toWeb(process.stdout) as WritableStream<Uint8Array>,
    Readable.toWeb(process.stdin) as ReadableStream<Uint8Array>,
  );
  const connection = app.connect(stream);
  log(`bridge started -> ${client.baseUrl}`);
  await connection.closed;
  log('bridge stopped (stdin closed)');
}
