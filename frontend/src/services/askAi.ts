import http from './interceptor';
import type {Result} from './types';

/** 「问 AI」的一次问询：选中的原文 + 落点来源，不建会话、不落库。 */
export interface AskAiQuery {
  readonly selection: string;
  readonly sourceKind?: string | null;
  readonly sourceRole?: string | null;
  readonly sessionTitle?: string | null;
  readonly nearbyText?: string | null;
  readonly modelId?: string | number | null;
}

export class AskAiAPI {
  static ask(query: AskAiQuery, signal?: AbortSignal): Promise<Result<string>> {
    return http.post<unknown, Result<string>>('/model/ask-ai', query, {
      timeout: 70_000,
      signal,
    });
  }
}
