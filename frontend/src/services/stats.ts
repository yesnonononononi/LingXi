import http from './interceptor';
import type {Result} from './types';
import type {ActivityMetric, DailyActivityVO} from '../types/activityStats';
import type {TokenUsageSummaryVO} from '../types/tokenUsage';

/** 日历年合法范围。越界一律在发请求之前拦掉，不做"让后端自己兜"的猜测。 */
const MIN_YEAR = 1970;
const MAX_YEAR = 9999;

/** UTC 偏移（分钟）绝对上限：现实存在的时区最坏是 ±14 小时。 */
const MAX_TZ_OFFSET_MINUTES = 14 * 60;

export interface DailyActivityQuery {
  year: number;
  metric: ActivityMetric;
  tzOffsetMinutes: number;
  signal?: AbortSignal;
}

/**
 * 活动读模型的只读查询。
 *
 * <p>一次请求拿整年数据（后端一条 `GROUP BY`），不走"拉会话列表再逐会话拉消息"的路子——
 * 那方案在会话数上是 O(n) 个 HTTP 请求，前端自己就把自己 DDoS 了。</p>
 */
export class ActivityStatsAPI {
  static async dailyActivity(query: DailyActivityQuery): Promise<Result<DailyActivityVO>> {
    if (!Number.isInteger(query.year) || query.year < MIN_YEAR || query.year > MAX_YEAR) {
      throw new Error(`年份非法: ${String(query.year)}`);
    }
    if (!Number.isInteger(query.tzOffsetMinutes) || Math.abs(query.tzOffsetMinutes) > MAX_TZ_OFFSET_MINUTES) {
      throw new Error(`时区偏移非法: ${String(query.tzOffsetMinutes)}`);
    }
    return http.get<unknown, Result<DailyActivityVO>>('/stats/daily-activity', {
      params: {
        year: query.year,
        metric: query.metric,
        tzOffsetMinutes: query.tzOffsetMinutes,
      },
      signal: query.signal,
    });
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
}
