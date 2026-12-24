/**
 * 统计数字的展示格式化。
 *
 * <p><b>为什么用 {@link Intl.NumberFormat} 的 compact 而不是自己除 1e8</b>：中文要「32.3亿」，
 * 英文要「3.2B」——数量级词本身是语言差异，不是数字差异。自己写 `value / 1e8 + '亿'`
 * 等于把中文化进了数值逻辑，英文界面只能靠再加一层 if 打补丁。Intl 的 compact 记法
 * 由语言数据决定单位，切换语言即自动正确。</p>
 */

import {t} from '../i18n';

/** 中文环境用「天/小时」，其余用 d/h —— 与 compact 一样的取舍：单位属于语言。 */
const isChinese = (locale: string): boolean => locale.toLowerCase().startsWith('zh');

/**
 * 千分位紧凑格式：`3230000000` → 中文「32.3亿」/ 英文「3.2B」。
 *
 * @param value  非负数值；非法或 <= 0 一律给「0」
 * @param locale 当前语言（`zh-CN` / `en-US`）
 * @returns 展示串
 */
export const formatCompactCount = (value: number, locale: string): string => {
  if (!Number.isFinite(value) || value <= 0) {
    return '0';
  }
  return new Intl.NumberFormat(locale, {
    notation: 'compact',
    maximumFractionDigits: 1,
  }).format(value);
};

/**
 * 毫秒时长：`138600000` → 中文「1 天 15 小时」/ 英文「1d 15h」。
 *
 * <p>只保留两级单位：再细到分钟只会让「累计时长」这类概要数字变得不可读。
 * 小于一分钟按分钟显示，避免出现「0 秒」这种看起来像没数据的值。</p>
 *
 * @param millis 毫秒
 * @param locale 当前语言
 * @returns 展示串
 */
export const formatDuration = (millis: number, locale: string): string => {
  const zh = isChinese(locale);
  if (!Number.isFinite(millis) || millis <= 0) {
    return zh ? '0 分钟' : '0 min';
  }
  const totalMinutes = Math.max(1, Math.round(millis / 60_000));
  const days = Math.floor(totalMinutes / 1440);
  const hours = Math.floor((totalMinutes % 1440) / 60);
  const minutes = totalMinutes % 60;
  if (days > 0) {
    return zh ? `${days} 天 ${hours} 小时` : `${days}d ${hours}h`;
  }
  if (hours > 0) {
    return zh ? `${hours} 小时 ${minutes} 分` : `${hours}h ${minutes}m`;
  }
  return zh ? `${minutes} 分钟` : `${minutes} min`;
};

/**
 * 天数：中文「45 天」/ 英文「45 d」。
 *
 * @param days   天数
 * @param locale 当前语言
 * @returns 展示串
 */
export const formatDays = (days: number, locale: string): string => {
  const safe = Number.isFinite(days) && days > 0 ? Math.floor(days) : 0;
  return isChinese(locale) ? `${safe} 天` : `${safe} d`;
};

/**
 * 本机时区的 `yyyy-MM-dd`。
 *
 * <p>不能用 `toISOString().slice(0, 10)`：那是 UTC 日期，东八区 0:00–8:00 会少一天 ——
 * 卡片上的「生成日期」与下载文件名会比用户的今天早一天。</p>
 *
 * @param date 时间点；默认此刻
 * @returns 本地日串
 */
export const localIsoDay = (date: Date = new Date()): string => {
  const month = String(date.getMonth() + 1).padStart(2, '0');
  const day = String(date.getDate()).padStart(2, '0');
  return `${date.getFullYear()}-${month}-${day}`;
};

/**
 * 用量分布项的展示名：合成键（UNKNOWN / UNBOUND / OTHER）走 i18n，其余用后端给的 label。
 *
 * <p>分布卡与分享卡片共用这一份映射：两边各写一遍，就会有一边把 `OTHER` 这样的英文裸键
 * 直接展示给用户。</p>
 *
 * @param item 分布项（key + 可选 label）
 * @returns 展示名
 */
export const resolveBreakdownItemLabel = (item: {key: string; label: string | null}): string => {
  if (item.label && item.label.trim()) {
    return item.label;
  }
  if (item.key === 'UNKNOWN') {
    return t('settings.profile.breakdownUnknownModel');
  }
  if (item.key === 'UNBOUND') {
    return t('settings.profile.breakdownUnboundWorkspace');
  }
  if (item.key === 'OTHER') {
    return t('settings.profile.breakdownOther');
  }
  return item.key;
};
