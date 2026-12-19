/**
 * LingXi ACP v1 统一接口契约与客户端（对应后端 /sessions 控制面与会话级 SSE）。
 */
import http from './interceptor';
import type {Result} from './types';
import type {ToolCallDecisionReceipt} from '../types/chat';
import {getApiBaseUrl} from '../utils/apiConfig';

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

export type AcpEvent =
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
  event: AcpEvent;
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

export const acpApi = {
  createSession: (body: CreateSessionRequest): Promise<Result<SessionSnapshot>> =>
    http.post<any, Result<SessionSnapshot>>('/sessions', body),

  listSessions: (params?: { cwd?: string; page?: number; pageSize?: number }): Promise<Result<SessionSnapshot[]>> =>
    http.get<any, Result<SessionSnapshot[]>>('/sessions', { params }),

  loadSession: (sessionId: string): Promise<Result<SessionSnapshot>> =>
    http.get<any, Result<SessionSnapshot>>(`/sessions/${encodeURIComponent(sessionId)}`),

  forkSession: (sessionId: string, fromTurnId: string): Promise<Result<SessionSnapshot>> =>
    http.post<any, Result<SessionSnapshot>>(`/sessions/${encodeURIComponent(sessionId)}/fork`, { fromTurnId }),

  deleteSession: (sessionId: string): Promise<Result<void>> =>
    http.delete<any, Result<void>>(`/sessions/${encodeURIComponent(sessionId)}`),

  patchConfig: (sessionId: string, body: ConfigPatchRequest): Promise<Result<SessionSnapshot>> =>
    http.patch<any, Result<SessionSnapshot>>(`/sessions/${encodeURIComponent(sessionId)}/config`, body),

  sendPrompt: (sessionId: string, body: PromptRequest): Promise<Result<PromptAcceptedResponse>> =>
    http.post<any, Result<PromptAcceptedResponse>>(`/sessions/${encodeURIComponent(sessionId)}/prompt`, body),

  cancelTurn: (sessionId: string): Promise<Result<void>> =>
    http.post<any, Result<void>>(`/sessions/${encodeURIComponent(sessionId)}/cancel`),

  respondInteraction: (sessionId: string, interactionId: string, body: InteractionResponseRequest):
    Promise<Result<ToolCallDecisionReceipt>> =>
    http.post<any, Result<ToolCallDecisionReceipt>>(
      `/sessions/${encodeURIComponent(sessionId)}/interactions/${encodeURIComponent(interactionId)}`,
      body,
    ),

  /** 返回会话级 ACP SSE 事件流地址（与 /prompt 命令面分离）。 */
  eventsUrl: (sessionId: string) =>
    `${getApiBaseUrl()}/sessions/${encodeURIComponent(sessionId)}/events`,
};
