/**
 * LingXi 统一 /sessions 接口契约与客户端（控制面 REST + 会话级 SSE 事件流）。
 */
import api from './api';

export interface ContentBlockText {
  type: 'text';
  text: string;
}

export interface ContentBlockImage {
  type: 'image';
  data?: string;
  mimeType?: string;
  uri?: string;
}

export interface ContentBlockResourceLink {
  type: 'resource_link';
  uri: string;
  name?: string;
  mimeType?: string;
}

export type ContentBlock = ContentBlockText | ContentBlockImage | ContentBlockResourceLink;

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
  | { type: 'agent_message_chunk'; messageId?: string | null; text?: string | null }
  | { type: 'agent_thought_chunk'; messageId?: string | null; text?: string | null }
  | { type: 'tool_call'; toolCallId?: string | null; name?: string | null; kind?: string | null; status: string; input?: unknown }
  | { type: 'tool_call_update'; toolCallId?: string | null; status: string; output?: unknown }
  | { type: 'permission_request'; interactionId?: string | null; toolCallId?: string | null; title?: string | null; payload?: unknown }
  | { type: 'elicitation_request'; interactionId?: string | null; toolCallId?: string | null; prompt?: string | null; schema?: unknown }
  | { type: 'usage_update'; inputTokens?: number | null; outputTokens?: number | null; cachedTokens?: number | null; totalTokens?: number | null }
  | { type: 'turn_completed'; stopReason: string; errorMessage?: string | null }
  | { type: 'lx.extension'; name: string; data: Record<string, unknown> };

export interface StreamEnvelope {
  seq: number;
  sessionId: string;
  turnId?: string | null;
  timestamp: string;
  event: StreamEvent;
}

export interface CreateSessionRequest {
  cwd?: string | null;
  name?: string | null;
  mode?: string | null;
  modelId?: string | null;
  permissionMode?: string | null;
  teamId?: string | null;
  executorAgentId?: string | null;
}

export interface ConfigPatchRequest {
  mode?: string | null;
  modelId?: string | null;
  permissionMode?: string | null;
}

export interface PromptRequest {
  prompt: ContentBlock[];
  commandId?: string;
  mode?: string;
}

export interface PromptAcceptedResponse {
  sessionId: string;
  turnId?: string | null;
  accepted: boolean;
  state: string;
}

export interface InteractionResponseRequest {
  commandId?: string;
  action: 'APPROVE' | 'REJECT' | 'ANSWER';
  expectedVersion?: number;
  text?: string;
}

export interface ApiResult<T> {
  code: number;
  msg?: string;
  data: T;
}

export const sessionsApi = {
  createSession: (body: CreateSessionRequest) =>
    api.post<ApiResult<SessionSnapshot>>('/sessions', body).then((r) => r.data.data),

  listSessions: (params?: { cwd?: string; page?: number; pageSize?: number }) =>
    api.get<ApiResult<SessionSnapshot[]>>('/sessions', { params }).then((r) => r.data.data),

  loadSession: (sessionId: string) =>
    api.get<ApiResult<SessionSnapshot>>(`/sessions/${encodeURIComponent(sessionId)}`).then((r) => r.data.data),

  forkSession: (sessionId: string, fromTurnId: string) =>
    api.post<ApiResult<SessionSnapshot>>(`/sessions/${encodeURIComponent(sessionId)}/fork`, { fromTurnId }).then((r) => r.data.data),

  deleteSession: (sessionId: string) =>
    api.delete<ApiResult<void>>(`/sessions/${encodeURIComponent(sessionId)}`).then(() => undefined),

  patchConfig: (sessionId: string, body: ConfigPatchRequest) =>
    api.patch<ApiResult<SessionSnapshot>>(`/sessions/${encodeURIComponent(sessionId)}/config`, body).then((r) => r.data.data),

  sendPrompt: (sessionId: string, body: PromptRequest) =>
    api.post<ApiResult<PromptAcceptedResponse>>(`/sessions/${encodeURIComponent(sessionId)}/prompt`, body).then((r) => r.data.data),

  cancelTurn: (sessionId: string) =>
    api.post<ApiResult<void>>(`/sessions/${encodeURIComponent(sessionId)}/cancel`).then(() => undefined),

  respondInteraction: (sessionId: string, interactionId: string, body: InteractionResponseRequest) =>
    api.post<ApiResult<unknown>>(
      `/sessions/${encodeURIComponent(sessionId)}/interactions/${encodeURIComponent(interactionId)}`,
      body,
    ).then((r) => r.data.data),

  /** 返回会话级统一 SSE 事件流地址（与 /prompt 命令面分离）。 */
  eventsUrl: (sessionId: string) =>
    `${api.defaults.baseURL ?? ''}/sessions/${encodeURIComponent(sessionId)}/events`,
};
