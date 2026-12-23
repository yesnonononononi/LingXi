import http from './interceptor';
import type {Result} from './types';
import {isOk} from '../utils/api';
import type {ToolCallAction, ToolCallDecisionReceipt, ToolCallVO} from '../types/chat';
import {t} from '../i18n';
import type {ChoiceAnswersPayload, ChoiceAnswersReceipt} from '../types/toolDecision';

/** 提交工具调用决策的载荷（对应后端 /sessions/{id}/interactions/{interactionId}）。 */
export interface ToolCallDecisionPayload {
  /** 归属会话（= session.id），用于归属校验与路径定位 */
  conversationId: number | string;
  /** 决策锚点：tool_call.id / 模型 call_id */
  toolCallId: string;
  /** 决策命令身份；同 ID 重试由后端查回首轮结论，不会重复提交 */
  commandId: string;
  /** 客户端看到的卡片版本；与库中不符即 STATE_CONFLICT（可判定，而非静默覆盖） */
  expectedVersion?: string | number | null;
  /** 动作判别：APPROVE 放行 / REJECT 终态拒绝 / ANSWER 作答 */
  action: ToolCallAction;
  /** 用户答复原文（ANSWER 必填） */
  text?: string;
  /** PLAN 卡片内嵌待拍板项答案映射（decisionId -> answer） */
  decisionAnswers?: Record<string, string>;
}

/**
 * 工具调用查询与人工决策 API：
 * - 单卡审批与作答统一走 `POST /sessions/{id}/interactions/{interactionId}`
 * - 批量选择题走 `POST /tool-call/choice-answers`
 * - 读侧查询走 `GET /tool-call/{toolCallId}` 与 `GET /tool-call/query`
 */
export class ToolCallAPI {
  static async answerChoices(payload: ChoiceAnswersPayload): Promise<ChoiceAnswersReceipt> {
    const res = await http.post<any, Result<ChoiceAnswersReceipt>>('/tool-call/choice-answers', payload);
    if (!isOk(res.code) || !res.data) throw new Error(res.errMsg || t('chat.choice.submitFailed'));
    return res.data;
  }

  /**
   * 提交人工审批或作答决策（JSON 回执，不建请求级 SSE）。
   *
   * <p>回执只承诺「决策已落库 + 恢复意图被怎么处理了」。请求失败不得擅自改动卡片的业务状态，
   * 卡片状态一律以回执携带的 `toolCall` 与后续会话级流事件为准。</p>
   */
  static async decide(payload: ToolCallDecisionPayload): Promise<ToolCallDecisionReceipt> {
    const sessionId = encodeURIComponent(String(payload.conversationId));
    const interactionId = encodeURIComponent(payload.toolCallId);
    const body: Record<string, unknown> = {
      action: payload.action,
      commandId: payload.commandId,
      expectedVersion: payload.expectedVersion ?? null,
      text: payload.text ?? '',
    };
    if (payload.decisionAnswers && Object.keys(payload.decisionAnswers).length > 0) {
      body.decisionAnswers = payload.decisionAnswers;
    }
    const res = await http.post<any, Result<ToolCallDecisionReceipt>>(
      `/sessions/${sessionId}/interactions/${interactionId}`,
      body
    );
    if (!isOk(res.code) || !res.data) {
      throw new Error(res.errMsg || t('chat.toolCall.submitFailed'));
    }
    return res.data;
  }

  /**
   * 按 toolCallId 查询聚合工具调用（工具调用详情的权威数据源）。
   *
   * <p>查到返回 VO；查不到返回 null；网络或请求异常直接向上抛出。</p>
   */
  static async find(toolCallId: string): Promise<ToolCallVO | null> {
    if (!toolCallId) return null;
    try {
      const res = await http.get<any, Result<ToolCallVO>>(`/tool-call/${encodeURIComponent(toolCallId)}`);
      if (isOk(res.code) && res.data) {
        return res.data;
      }
      console.warn(`[ToolCallAPI.find] 未查询到工具调用 ${toolCallId}（code=${res.code}）`);
      return null;
    } catch (err) {
      console.warn(`[ToolCallAPI.find] 查询工具调用失败 ${toolCallId}:`, err);
      throw err;
    }
  }

  /** 按会话查询其全部工具调用。 */
  static async query(conversationId: number | string): Promise<ToolCallVO[]> {
    try {
      const res = await http.get<any, Result<ToolCallVO[]>>(
        `/tool-call/query?conversationId=${encodeURIComponent(String(conversationId))}`
      );
      if (isOk(res.code) && Array.isArray(res.data)) {
        return res.data;
      }
    } catch (err) {
      console.error(`Failed to query tool calls for ${conversationId}:`, err);
    }
    return [];
  }
}
