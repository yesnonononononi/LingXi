/**
 * 面向 LingXi 后端统一 /sessions 接口的薄 HTTP + SSE 客户端。
 * 所有诊断日志只输出到 stderr，避免污染 `lx acp` 模式的 stdout JSON-RPC 流。
 */

export interface ConfigOptionValue {
  value: string;
  name: string;
  description?: string | null;
}

export interface ConfigOption {
  id: string;
  name: string;
  category: string;
  currentValue?: string | null;
  options: ConfigOptionValue[];
}

export interface SessionSnapshot {
  sessionId: string;
  cwd?: string | null;
  title?: string | null;
  status: string;
  currentMode: string;
  availableModes: string[];
  permissionMode?: string | null;
  modelId?: string | null;
  configOptions: ConfigOption[];
  createdAt?: string | null;
  updatedAt?: string | null;
}

export type StreamEvent =
  | { type: 'user_message_chunk'; messageId?: string | null; text?: string | null }
  | { type: 'agent_message_chunk'; messageId?: string | null; text?: string | null }
  | { type: 'agent_thought_chunk'; messageId?: string | null; text?: string | null }
  | {
      type: 'tool_call';
      toolCallId?: string | null;
      name?: string | null;
      kind?: string | null;
      status: string;
      input?: unknown;
      locations?: ToolCallLocation[] | null;
      content?: ToolCallContent[] | null;
    }
  | { type: 'tool_call_update'; toolCallId?: string | null; status: string; output?: unknown }
  | { type: 'permission_request'; interactionId?: string | null; toolCallId?: string | null; title?: string | null; payload?: unknown }
  | { type: 'elicitation_request'; interactionId?: string | null; toolCallId?: string | null; prompt?: string | null; schema?: unknown }
  | { type: 'usage_update'; used: number; size: number }
  | { type: 'turn_completed'; stopReason: string; errorMessage?: string | null }
  | { type: 'lx.extension'; name: string; data: Record<string, unknown> };

export interface ToolCallLocation {
  path: string;
  line?: number | null;
}

/** 工具调用的内容项：目前只投影 diff 一种（oldText/newText 取工具入参里的改动片段）。 */
export type ToolCallContent = {
  type: 'diff';
  path: string;
  oldText?: string | null;
  newText: string;
};

export interface StreamEnvelope {
  seq: number;
  sessionId: string;
  turnId?: string | null;
  timestamp: string;
  event: StreamEvent;
}

export interface PromptAcceptedResponse {
  sessionId: string;
  turnId?: string | null;
  accepted: boolean;
  state: string;
}

/** 一页会话历史（session/load 回放用）：每轮给正序的事件，契约与实时 SSE 同一份。 */
export interface AcpHistoryTurn {
  turnId?: string | null;
  events: StreamEvent[];
}

export interface AcpHistoryPage {
  sessionId: string;
  turns: AcpHistoryTurn[];
  nextCursor?: string | null;
  hasMore: boolean;
}

interface ApiResult<T> {
  code: number;
  msg?: string;
  data: T;
}

export class LingXiClient {
  readonly baseUrl: string;
  private readonly token?: string;

  /**
   * @param baseUrl 后端基址（末尾斜杠会被剔除）
   * @param token 设备接入凭证；后端统一走 Bearer 鉴权，缺凭证时请求会 401
   */
  constructor(baseUrl: string, token?: string) {
    this.baseUrl = baseUrl.replace(/\/+$/, '');
    this.token = token && token.trim() ? token.trim() : undefined;
  }

  /** 所有出站请求（REST + SSE）共用的鉴权头；无凭证时不发头，由后端决定是否 401。 */
  private authHeaders(): Record<string, string> {
    return this.token ? { Authorization: `Bearer ${this.token}` } : {};
  }

  private async request<T>(path: string, init?: RequestInit): Promise<T> {
    const res = await fetch(`${this.baseUrl}${path}`, {
      ...init,
      headers: {
        'Content-Type': 'application/json',
        ...this.authHeaders(),
        ...(init?.headers ?? {}),
      },
    });
    if (!res.ok) {
      const body = await res.text().catch(() => '');
      throw new Error(`HTTP ${res.status} ${path}: ${body}`);
    }
    const payload = (await res.json()) as ApiResult<T>;
    if (payload && typeof payload === 'object' && 'code' in payload && payload.code !== 200 && payload.code !== 0) {
      throw new Error(payload.msg || `LingXi API error code=${payload.code}`);
    }
    return payload.data;
  }

  createSession(body: {
    cwd?: string | null;
    name?: string | null;
    mode?: string | null;
    modelId?: string | null;
    permissionMode?: string | null;
  }): Promise<SessionSnapshot> {
    return this.request<SessionSnapshot>('/sessions', {
      method: 'POST',
      body: JSON.stringify(body),
    });
  }

  listSessions(params?: { cwd?: string; page?: number; pageSize?: number }): Promise<SessionSnapshot[]> {
    const search = new URLSearchParams();
    if (params?.cwd) search.set('cwd', params.cwd);
    if (params?.page) search.set('page', String(params.page));
    if (params?.pageSize) search.set('pageSize', String(params.pageSize));
    const query = search.toString();
    return this.request<SessionSnapshot[]>(`/sessions${query ? `?${query}` : ''}`);
  }

  loadSession(sessionId: string): Promise<SessionSnapshot> {
    return this.request<SessionSnapshot>(`/sessions/${encodeURIComponent(sessionId)}`);
  }

  /** 一页会话历史：游标指向更早的一页，调用方倒序取全再正序回放。 */
  listSessionHistory(sessionId: string, cursor?: string | null, size?: number): Promise<AcpHistoryPage> {
    const search = new URLSearchParams();
    if (cursor) search.set('cursor', cursor);
    if (size) search.set('size', String(size));
    const query = search.toString();
    return this.request<AcpHistoryPage>(
      `/sessions/${encodeURIComponent(sessionId)}/history${query ? `?${query}` : ''}`,
    );
  }

  deleteSession(sessionId: string): Promise<void> {
    return this.request<void>(`/sessions/${encodeURIComponent(sessionId)}`, { method: 'DELETE' });
  }

  patchConfig(
    sessionId: string,
    body: { mode?: string | null; modelId?: string | null; permissionMode?: string | null },
  ): Promise<SessionSnapshot> {
    return this.request<SessionSnapshot>(`/sessions/${encodeURIComponent(sessionId)}/config`, {
      method: 'PATCH',
      body: JSON.stringify(body),
    });
  }

  setSessionTitle(sessionId: string, title: string): Promise<SessionSnapshot> {
    return this.request<SessionSnapshot>(`/sessions/${encodeURIComponent(sessionId)}/title`, {
      method: 'PATCH',
      body: JSON.stringify({ title }),
    });
  }

  sendPrompt(
    sessionId: string,
    body: { prompt: Array<{ type: 'text'; text: string } | { type: 'image'; data?: string; mimeType?: string; uri?: string }>; commandId?: string; mode?: string },
  ): Promise<PromptAcceptedResponse> {
    return this.request<PromptAcceptedResponse>(`/sessions/${encodeURIComponent(sessionId)}/prompt`, {
      method: 'POST',
      body: JSON.stringify(body),
    });
  }

  cancelTurn(sessionId: string): Promise<void> {
    return this.request<void>(`/sessions/${encodeURIComponent(sessionId)}/cancel`, { method: 'POST' });
  }

  respondInteraction(
    sessionId: string,
    interactionId: string,
    body: { action: 'APPROVE' | 'REJECT' | 'ANSWER'; commandId?: string; expectedVersion?: number; text?: string },
  ): Promise<unknown> {
    return this.request<unknown>(
      `/sessions/${encodeURIComponent(sessionId)}/interactions/${encodeURIComponent(interactionId)}`,
      { method: 'POST', body: JSON.stringify(body) },
    );
  }

  /**
   * 订阅会话级 SSE 事件流：收到后端 `READY` 帧后触发 `onReady`，确保调用方在订阅就绪后再发 prompt。
   */
  async subscribeEvents(
    sessionId: string,
    onEnvelope: (envelope: StreamEnvelope) => void,
    signal?: AbortSignal,
    onReady?: () => void,
  ): Promise<void> {
    const url = `${this.baseUrl}/sessions/${encodeURIComponent(sessionId)}/events`;
    const res = await fetch(url, {
      headers: { Accept: 'text/event-stream', ...this.authHeaders() },
      signal,
    });
    if (!res.ok || !res.body) {
      throw new Error(`SSE connect failed (${res.status}) for ${url}`);
    }

    const reader = res.body.getReader();
    const decoder = new TextDecoder();
    let buffer = '';
    let eventName = 'message';
    let dataLines: string[] = [];
    let readyFired = false;

    const signalReady = () => {
      if (!readyFired) {
        readyFired = true;
        onReady?.();
      }
    };

    const flush = () => {
      if (dataLines.length === 0) return;
      const raw = dataLines.join('\n');
      dataLines = [];
      const currentEvent = eventName;
      eventName = 'message';
      if (currentEvent === 'READY') {
        signalReady();
        return;
      }
      if (currentEvent === 'HEARTBEAT') return;
      if (currentEvent === 'envelope' || currentEvent === 'message') {
        signalReady();
        try {
          onEnvelope(JSON.parse(raw) as StreamEnvelope);
        } catch (err) {
          process.stderr.write(`[lx-cli] failed to parse SSE frame: ${String(err)}\n`);
        }
      }
    };

    while (true) {
      const { value, done } = await reader.read();
      if (done) break;
      buffer += decoder.decode(value, { stream: true });
      const lines = buffer.split(/\r?\n/);
      buffer = lines.pop() ?? '';
      for (const line of lines) {
        if (line === '') {
          flush();
        } else if (line.startsWith('event:')) {
          eventName = line.slice(6).trim();
        } else if (line.startsWith('data:')) {
          dataLines.push(line.slice(5).trimStart());
        }
      }
    }
    flush();
  }
}
