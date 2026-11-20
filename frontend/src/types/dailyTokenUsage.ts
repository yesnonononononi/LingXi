/**
 * 每日 Token 用量的接口契约类型（对应后端 `com.summit.dp.stats.application.vo`）。
 *
 * <p>只描述后端真实返回的字段，不在前端"顺手"补算 totalTokens / maxDailyTokens：
 * 顶部合计与分档阈值必须来自同一批数据，前端再算一遍等于多一份口径。</p>
 *
 * <p><b>没有 metric、没有 tzOffsetMinutes</b>：口径只有 Token 用量一档，窗口只有今年，
 * 切天发生在后端结算时。类型里留着这两个字段，就等于承认它们还能变。</p>
 */

/** 有用量的一天。`day` 是本地时区的 yyyy-MM-dd。 */
export interface DailyTokenUsagePointVO {
  day: string;
  tokens: number;
}

/** 今年的每日 Token 用量。`days` 稀疏：只含真正有用量的天，补零交给渲染层。 */
export interface DailyTokenUsageVO {
  year: number;
  totalTokens: number;
  maxDailyTokens: number;
  days: DailyTokenUsagePointVO[];
}
