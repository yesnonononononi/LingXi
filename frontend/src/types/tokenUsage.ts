/**
 * Token 累计用量的接口契约（对应后端 `TokenUsageSummaryVO`）。
 *
 * <p><b>为什么这些数值是 number 而不是 string</b>：后端全局把 `Long` 序列化成字符串以防雪花 ID
 * 丢精度，但统计量显式挂了 `PlainLongSerializer` 输出为数字。前端要拿它们做除法与比较，
 * 类型上就应当如实声明为 number —— 声明成 string 会让 `Number()` 转换散落在每个使用点。</p>
 *
 * <p>`refreshedAt` 为 `null` 表示从未结算过（例如升级后还没结束过任何一轮）。</p>
 */
export interface TokenUsageSummaryVO {
  /** 历史累计 token 总量；账单口径，删会话不会回退。 */
  totalTokens: number;
  inputTokens: number;
  outputTokens: number;
  cacheTokens: number;
  reasoningTokens: number;
  /** 已计入累计的轮次数。 */
  turnCount: number;
  /** 单日最高 token 用量（按本地日聚合）。 */
  peakDailyTokens: number;
  /** 今天已用 token（后端已按本地日修正）。 */
  todayTokens: number;
  /** 最长任务用时（毫秒）。 */
  longestTaskMillis: number;
  longestStreakDays: number;
  /** 当前连续使用天数（后端已按本地日修正：断档即 0）。 */
  currentStreakDays: number;
  refreshedAt: string | null;
}
