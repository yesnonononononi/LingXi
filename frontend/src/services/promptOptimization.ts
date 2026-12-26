import http from './interceptor';
import type {Result} from './types';

/** 提示词优化：模型由后端按设置里的旁路模型决定，前端不再传模型标识。 */
export class PromptOptimizationAPI {
  static optimize(prompt: string, signal?: AbortSignal, sessionId?: string | null): Promise<Result<string>> {
    return http.post<unknown, Result<string>>('/model/optimize-prompt', {
      prompt,
      sessionId: sessionId ?? null,
    }, {
      timeout: 70_000,
      signal,
    });
  }
}
