/**
 * Token 累计用量、分布、统计偏好与超限提醒的接口契约
 * （对应后端 `com.summit.dp.stats.application.vo` / `ProfileStats` / `TokenUsageAlertEvent`）。
 */

export type HeatmapWeekStart = 'MONDAY' | 'SUNDAY';
export type HeatmapPalette = 'BLUE' | 'GREEN' | 'GRAY';
export type TokenUsageGroupBy = 'MODEL' | 'WORKSPACE';
export type TokenUsageRange = '7D' | '30D' | 'ALL';

/** 用量统计偏好（对应 settings.json 的 profileStats 分组）。 */
export interface ProfileStatsConfig {
  /** 统计是否计入定时任务与子代理轮次。 */
  includeAutomation: boolean;
  /** 单日用量超限提醒开关。 */
  dailyAlertEnabled: boolean;
  /** 单日用量阈值（token）；0 表示不设阈值。 */
  dailyAlertThresholdTokens: number;
  /** 热力图周首日：MONDAY / SUNDAY（纯前端展示）。 */
  weekStartsOn: HeatmapWeekStart;
  /** 热力图色阶：BLUE / GREEN / GRAY（纯前端展示）。 */
  heatmapPalette: HeatmapPalette;
  /** 业务时区：SYSTEM 或 IANA 时区 ID，决定切天口径。 */
  businessTimeZone: string;
}

export const DEFAULT_PROFILE_STATS: ProfileStatsConfig = {
  includeAutomation: true,
  dailyAlertEnabled: false,
  dailyAlertThresholdTokens: 20_000_000,
  weekStartsOn: 'MONDAY',
  heatmapPalette: 'BLUE',
  businessTimeZone: 'SYSTEM',
};

/** 归一后端或局部配置为完整合法的 ProfileStatsConfig。 */
export function resolveProfileStats(raw?: Partial<ProfileStatsConfig> | null): ProfileStatsConfig {
  const weekStartsOn: HeatmapWeekStart = raw?.weekStartsOn === 'SUNDAY' ? 'SUNDAY' : 'MONDAY';
  const paletteRaw = raw?.heatmapPalette;
  const heatmapPalette: HeatmapPalette =
    paletteRaw === 'GREEN' || paletteRaw === 'GRAY' ? paletteRaw : 'BLUE';
  const threshold =
    typeof raw?.dailyAlertThresholdTokens === 'number' && Number.isFinite(raw.dailyAlertThresholdTokens)
      ? Math.max(0, Math.round(raw.dailyAlertThresholdTokens))
      : DEFAULT_PROFILE_STATS.dailyAlertThresholdTokens;
  const tz = typeof raw?.businessTimeZone === 'string' && raw.businessTimeZone.trim()
    ? raw.businessTimeZone.trim()
    : DEFAULT_PROFILE_STATS.businessTimeZone;
  return {
    includeAutomation: raw?.includeAutomation ?? DEFAULT_PROFILE_STATS.includeAutomation,
    dailyAlertEnabled: raw?.dailyAlertEnabled ?? DEFAULT_PROFILE_STATS.dailyAlertEnabled,
    dailyAlertThresholdTokens: threshold,
    weekStartsOn,
    heatmapPalette,
    businessTimeZone: tz,
  };
}

/** 统计查询共用口径参数。 */
export interface TokenUsageStatsQueryParams {
  year?: number;
  includeAutomation?: boolean;
  timeZone?: string;
}

/** 用量分布查询参数。 */
export interface TokenUsageBreakdownParams extends TokenUsageStatsQueryParams {
  groupBy?: TokenUsageGroupBy;
  range?: TokenUsageRange;
  limit?: number;
}

/** Token 累计用量的展示读数（对应后端 TokenUsageSummaryVO）。 */
export interface TokenUsageSummaryVO {
  /** 历史累计 token 总量；账单口径，删会话不会回退。 */
  totalTokens: number;
  inputTokens: number;
  outputTokens: number;
  cacheTokens: number;
  reasoningTokens: number;
  /** 已计入累计的轮次数。 */
  turnCount: number;
  /** 单日最高 token 用量（按生效时区本地日聚合）。 */
  peakDailyTokens: number;
  /** 今天已用 token（生效时区的本地日）。 */
  todayTokens: number;
  /** 最长任务用时（毫秒）。 */
  longestTaskMillis: number;
  longestStreakDays: number;
  /** 当前连续使用天数（今日未用则从昨日回溯）。 */
  currentStreakDays: number;
  refreshedAt: string | null;
  /** 今日用量是否已达到提醒阈值。 */
  alertTriggered?: boolean;
  /** 生效的单日提醒阈值（token）。 */
  dailyAlertThresholdTokens?: number;
  /** 生效业务时区的 ID（如 Asia/Shanghai）。 */
  effectiveTimeZone?: string;
}

/** 用量分布单项（对应后端 TokenUsageBreakdownItemVO）。 */
export interface TokenUsageBreakdownItemVO {
  /** 分组键；合成项为 UNKNOWN / UNBOUND / OTHER。 */
  key: string;
  /** 展示名；合成项为 null。 */
  label: string | null;
  /** 次要说明（工作区项为规范化目录）；模型项为 null。 */
  secondaryLabel: string | null;
  totalTokens: number;
  inputTokens: number;
  outputTokens: number;
  cacheTokens: number;
  turnCount: number;
  /** 占窗口内总量的比例（0~1）。 */
  shareRatio: number;
  /** 缓存命中率（0~1）。 */
  cacheHitRate: number;
}

/** 用量分布响应（对应后端 TokenUsageBreakdownVO）。 */
export interface TokenUsageBreakdownVO {
  groupBy: TokenUsageGroupBy;
  range: TokenUsageRange;
  totalTokens: number;
  items: TokenUsageBreakdownItemVO[];
}

/** 单日 Token 用量超限提醒事件（SSE `TOKEN_USAGE_ALERT`）。 */
export interface TokenUsageAlertEvent {
  eventId: string;
  statDay: string;
  todayTokens: number;
  thresholdTokens: number;
  includeAutomation: boolean;
  timestamp: number;
}
