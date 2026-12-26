import http from './interceptor';
import type {Result} from './types';

/**
 * 「问 AI」的一次问询：选中的原文 + 落点来源 + 本轮追问，对话上下文由后端按对话标识保留。
 *
 * <p>模型不由前端指定：后端统一走设置里的旁路模型，未配置时直接给中文终态提示。</p>
 */
export interface AskAiQuery {
  readonly selection: string;
  readonly sourceKind?: string | null;
  readonly sourceRole?: string | null;
  readonly sessionTitle?: string | null;
  readonly nearbyText?: string | null;
  readonly fileName?: string | null;
  /** 续聊的对话标识；空表示新开一段对话 */
  readonly conversationId?: string | null;
  /** 本轮追问；首轮可空（后端按「解释这段文本」处理） */
  readonly question?: string | null;
  /** 当前所在会话标识（可选）；供后端渲染旁路模型动态请求头 */
  readonly sessionId?: string | null;
  /** 界面语言代码（zh-CN / en-US）：模型按它输出释义，不受原文语言影响 */
  readonly locale?: string | null;
}

/** 一次问询的结果：对话标识与本轮回答。 */
export interface AskAiAnswer {
  readonly conversationId: string;
  readonly answer: string;
}

export class AskAiAPI {
  static ask(query: AskAiQuery, signal?: AbortSignal): Promise<Result<AskAiAnswer>> {
    return http.post<unknown, Result<AskAiAnswer>>('/model/ask-ai', query, {
      timeout: 70_000,
      signal,
    });
  }

  /** 清除一段对话在后端内存里的上下文；清不掉也只是等淘汰，不拦用户。 */
  static clear(conversationId: string): Promise<Result<unknown>> {
    return http.post<unknown, Result<unknown>>('/model/ask-ai/clear', {conversationId}, {
      timeout: 10_000,
    });
  }
}
