import http from './interceptor';
import type {Result} from './types';
import type {DailyTokenUsageVO} from '../types/dailyTokenUsage';
import type {TokenUsageSummaryVO} from '../types/tokenUsage';

/**
 * 今年每日 Token 用量。
 *
 * <p>一次请求拿整年数据（后端一条 `GROUP BY`），不走"拉会话列表再逐会话拉消息"的路子——
 * 那方案在会话数上是 O(n) 个 HTTP 请求，前端自己就把自己 DDoS 了。</p>
 *
 * <p><b>没有参数</b>：口径唯一、窗口唯一、切天已在结算时完成。这里曾经有
 * {@code year} / {@code metric} / {@code tzOffsetMinutes} 三个入参与配套的入参校验，
 * 它们现在都无处可传——留着只会让下一个调用方以为能查去年。</p>
 */
export class DailyTokenUsageAPI {
  static async dailyTokens(signal?: AbortSignal): Promise<Result<DailyTokenUsageVO>> {
    return http.get<unknown, Result<DailyTokenUsageVO>>('/stats/daily-tokens', {signal});
  }
}

/**
 * Token 累计用量读数。
 *
 * <p>后端返回的是一份已经算好的单行快照（结算在终态事件之后异步进行），
 * 所以这里就是一次普通 GET：没有任何聚合参数，也没有「按会话/按模型」的维度可选 ——
 * 需要新维度时应当先在结算侧定义口径，而不是让前端在展示层再拼一遍。</p>
 */
export class TokenUsageStatsAPI {
  static async summary(signal?: AbortSignal): Promise<Result<TokenUsageSummaryVO>> {
    return http.get<unknown, Result<TokenUsageSummaryVO>>('/stats/token-usage', {signal});
  }

  /**
   * 清空 Token 用量统计账本（重置）：累计用量、活动热力图与用量分布同源，一起归零。
   */
  static async resetUsage(): Promise<Result<void>> {
    return http.post<unknown, Result<void>>('/stats/token-usage/reset');
  }
}
