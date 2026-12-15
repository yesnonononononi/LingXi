/**
 * 运行态数值格式化。
 *
 * <p>耗时与 token 在后端是 `Long`，线上是十进制字符串（见 `JsonConfig`）：这里统一转成展示文本。
 * 未落终态的行（`durationMs` 为 null）显示占位符而不是 0。</p>
 */

/** 无值占位符：不是 0，是「还没有这个事实」。 */
const PLACEHOLDER = '—';

/**
 * 毫秒 → `340ms` / `1.2s`。
 *
 * @param raw 后端返回的耗时字符串；null / 空串表示尚未产生耗时
 */
export function formatWorkflowDuration(raw: string | null | undefined): string {
  if (raw === null || raw === undefined || raw === '') return PLACEHOLDER;
  const millis = Number(raw);
  if (!Number.isFinite(millis) || millis < 0) return PLACEHOLDER;
  if (millis < 1000) return `${Math.round(millis)}ms`;
  return `${(millis / 1000).toFixed(1)}s`;
}

/**
 * token 数 → 千分位文本；`'0'` 就是 0，不做真值判断。
 *
 * @param raw 后端返回的 token 字符串
 */
export function formatWorkflowTokens(raw: string | null | undefined): string {
  if (raw === null || raw === undefined || raw === '') return '0';
  const value = Number(raw);
  if (!Number.isFinite(value)) return raw;
  return value.toLocaleString('en-US');
}
