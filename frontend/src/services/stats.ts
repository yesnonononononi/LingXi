import http from './interceptor';
import type {Result} from './types';
import type {DailyTokenUsageVO} from '../types/dailyTokenUsage';
import type {
  TokenUsageBreakdownParams,
  TokenUsageBreakdownVO,
  TokenUsageStatsQueryParams,
  TokenUsageSummaryVO,
} from '../types/tokenUsage';

function buildStatsQuery(params?: TokenUsageStatsQueryParams): Record<string, string | number | boolean> {
  const query: Record<string, string | number | boolean> = {};
  if (params?.year !== undefined) {
    query.year = params.year;
  }
  if (params?.includeAutomation !== undefined) {
    query.includeAutomation = params.includeAutomation;
  }
  if (params?.timeZone) {
    query.timeZone = params.timeZone;
  }
  return query;
}

/**
 * 每日 Token 用量（活动热力图数据源）。
 *
 * <p>支持按次传入 {@code year} / {@code includeAutomation} / {@code timeZone}；
 * 省略时后端默认使用 settings.json 中生效的 profileStats 口径。</p>
 */
export class DailyTokenUsageAPI {
  static async dailyTokens(
    paramsOrSignal?: TokenUsageStatsQueryParams | AbortSignal,
    signal?: AbortSignal,
  ): Promise<Result<DailyTokenUsageVO>> {
    const isSignal = typeof AbortSignal !== 'undefined' && paramsOrSignal instanceof AbortSignal;
    const params = isSignal ? undefined : (paramsOrSignal as TokenUsageStatsQueryParams | undefined);
    const resolvedSignal = isSignal ? (paramsOrSignal as AbortSignal) : signal;
    return http.get<unknown, Result<DailyTokenUsageVO>>('/stats/daily-tokens', {
      params: buildStatsQuery(params),
      signal: resolvedSignal,
    });
  }
}

/**
 * Token 累计用量与分布读数。
 */
export class TokenUsageStatsAPI {
  static async summary(
    paramsOrSignal?: TokenUsageStatsQueryParams | AbortSignal,
    signal?: AbortSignal,
  ): Promise<Result<TokenUsageSummaryVO>> {
    const isSignal = typeof AbortSignal !== 'undefined' && paramsOrSignal instanceof AbortSignal;
    const params = isSignal ? undefined : (paramsOrSignal as TokenUsageStatsQueryParams | undefined);
    const resolvedSignal = isSignal ? (paramsOrSignal as AbortSignal) : signal;
    return http.get<unknown, Result<TokenUsageSummaryVO>>('/stats/token-usage', {
      params: buildStatsQuery(params),
      signal: resolvedSignal,
    });
  }

  static async breakdown(
    params: TokenUsageBreakdownParams = {},
    signal?: AbortSignal,
  ): Promise<Result<TokenUsageBreakdownVO>> {
    const query = buildStatsQuery(params);
    if (params.groupBy) {
      query.groupBy = params.groupBy;
    }
    if (params.range) {
      query.range = params.range;
    }
    if (params.limit !== undefined) {
      query.limit = params.limit;
    }
    return http.get<unknown, Result<TokenUsageBreakdownVO>>('/stats/token-breakdown', {
      params: query,
      signal,
    });
  }

  /**
   * 清空 Token 用量统计账本（重置）：累计用量、活动热力图与用量分布同源，一起归零。
   */
  static async resetUsage(): Promise<Result<void>> {
    return http.post<unknown, Result<void>>('/stats/token-usage/reset');
  }
}
