/**
 * 时间戳解析的唯一实现。
 *
 * 收敛原因：后端时间字段既有数字时间戳也有 ISO 字符串，
 * 各处在 `new Date(x).getTime()` 之后有的校验 NaN 有的不校验，
 * 且解析失败时普遍用 `Date.now()` 冒充，导致历史记录被排到最新位置。
 */

/** 解析时间戳；失败返回 null，由调用方决定降级方式 */
export function parseTimestamp(value: unknown): number | null {
  if (value === null || value === undefined || value === '') return null;

  if (typeof value === 'number') {
    return Number.isFinite(value) ? value : null;
  }

  if (typeof value === 'string') {
    const trimmed = value.trim();
    if (!trimmed) return null;
    // 纯数字字符串按毫秒时间戳处理，避免 new Date('1712345678901') 被当成非法日期
    if (/^\d+$/.test(trimmed)) {
      const n = Number(trimmed);
      return Number.isFinite(n) ? n : null;
    }
    const t = new Date(trimmed).getTime();
    return Number.isNaN(t) ? null : t;
  }

  return null;
}

/** 解析时间戳；失败时返回调用方给定的 fallback */
export function parseTimestampOr(value: unknown, fallback: number): number {
  return parseTimestamp(value) ?? fallback;
}

/**
 * 格式化本地日期时间为 `YYYY-MM-DD HH:mm:ss`；解析不出时返回空串。
 *
 * <p>与 {@link parseTimestamp} 同源：会话导出与悬浮提示都用这一份，避免各写一遍补零逻辑
 * （历史上导出模块自己留了一份私有实现，时间字段一改就得改两处）。</p>
 */
export function formatDateTime(value: unknown): string {
  const ts = value instanceof Date ? value.getTime() : parseTimestamp(value);
  if (ts === null) return '';
  const date = new Date(ts);
  if (Number.isNaN(date.getTime())) return '';
  const pad = (n: number): string => String(n).padStart(2, '0');
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`
    + ` ${pad(date.getHours())}:${pad(date.getMinutes())}:${pad(date.getSeconds())}`;
}
