/**
 * 会话级时序汇总的展示派生（与 token 构成无关，纯格式化）。
 *
 * <p><b>为什么集中在这里</b>：面板模板只做渲染，不做单位换算；单测也只需要测这几个纯函数。
 * 所有入参都是「后端已算好的数」，这里<b>不做任何除法</b>（TPS 是后端 Σ输出/Σ生成时长 算出来的，
 * 前端再拿 token 数除以毫秒数就等于换了一套口径）。</p>
 *
 * <p>未知一律返回空串/`null`，模板据此整行不渲染 —— 与 token 构成面板的渲染铁律一致：
 * `null` 是「不知道」，与 0 相反。</p>
 */
import type {SessionTimingStats} from '../../types/tokenAudit';
import {formatRatioPercent, formatTokenAmount} from './tokenAuditPresentation';

/** 时序汇总里的一行。 */
export interface TokenAuditTimingRow {
  /** 稳定标识，供模板 `:key`。 */
  key: string;
  /** 标签 i18n 键。 */
  labelKey: string;
  /** 已格式化的值文本；调用方保证非空。 */
  valueText: string;
  /** 说明气泡的 i18n 键；`null` 表示该行不需要气泡。 */
  hintKey: string | null;
}

/** 是否是可用于展示的有限数值。 */
const isKnown = (value?: number | null): value is number =>
  value !== null && value !== undefined && Number.isFinite(value);

/**
 * 毫秒格式化：短耗时给毫秒，长耗时换算成分秒。
 *
 * <p>不用「秒 + 两位小数」通吃：首字延迟常见几百毫秒，`0.42 s` 反而不如 `420 ms` 直观。</p>
 *
 * @param millis 毫秒；未知返回空串
 * @returns 如 `420 ms`、`3.6 s`、`1 m 12 s`
 */
export function formatDuration(millis?: number | null): string {
  if (!isKnown(millis)) return '';
  if (millis < 1000) return `${Math.max(Math.round(millis), 0)} ms`;
  if (millis < 60_000) return `${(millis / 1000).toFixed(1)} s`;
  const totalSeconds = Math.round(millis / 1000);
  return `${Math.floor(totalSeconds / 60)} m ${totalSeconds % 60} s`;
}

/**
 * 输出速度格式化（tokens/秒）。
 *
 * @param rate 每秒 token 数；未知返回空串
 * @returns 如 `42.7`
 */
export function formatTokensPerSecond(rate?: number | null): string {
  if (!isKnown(rate)) return '';
  return rate.toFixed(1);
}

/**
 * 派生时序汇总的展示行。
 *
 * <p>顺序固定：模型用时 → 平均首字 → 输出速度 → 输出 token → 工具调用 → 缓存命中。
 * 未知项直接跳过（不占位、不画「—」），因为整块在没有数据时本来就不渲染。</p>
 *
 * @param timing 已归一的时序汇总
 * @returns 可渲染的行；没有可用数据时返回空数组
 */
export function resolveTimingRows(timing?: SessionTimingStats | null): TokenAuditTimingRow[] {
  if (!timing) return [];
  const rows: TokenAuditTimingRow[] = [];
  const duration = formatDuration(timing.modelMillis);
  if (duration) {
    rows.push({key: 'modelMillis', labelKey: 'chat.tokenAudit.timing.modelTime',
      valueText: duration, hintKey: 'chat.tokenAudit.timing.modelTimeHint'});
  }
  const firstToken = formatDuration(timing.avgFirstTokenMillis);
  if (firstToken) {
    rows.push({key: 'avgFirstTokenMillis', labelKey: 'chat.tokenAudit.timing.firstToken',
      valueText: firstToken, hintKey: 'chat.tokenAudit.timing.firstTokenHint'});
  }
  const rate = formatTokensPerSecond(timing.tokensPerSecond);
  if (rate) {
    rows.push({key: 'tokensPerSecond', labelKey: 'chat.tokenAudit.timing.tokensPerSecond',
      valueText: `${rate} tok/s`, hintKey: 'chat.tokenAudit.timing.tokensPerSecondHint'});
  }
  const outputTokens = formatTokenAmount(timing.outputTokens);
  if (outputTokens) {
    rows.push({key: 'outputTokens', labelKey: 'chat.tokenAudit.timing.outputTokens',
      valueText: outputTokens, hintKey: null});
  }
  if (isKnown(timing.toolCallCount)) {
    rows.push({key: 'toolCallCount', labelKey: 'chat.tokenAudit.timing.toolCalls',
      valueText: String(timing.toolCallCount), hintKey: null});
  }
  const cacheHit = formatRatioPercent(timing.cacheHitRatio);
  if (cacheHit) {
    rows.push({key: 'cacheHitRatio', labelKey: 'chat.tokenAudit.timing.cacheHit',
      valueText: cacheHit, hintKey: null});
  }
  return rows;
}
