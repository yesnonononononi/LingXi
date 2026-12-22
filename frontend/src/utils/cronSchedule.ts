/**
 * 标准 5 段 Cron 表达式（分 时 日 月 周）的无依赖双向解析与序列化工具。
 *
 * <p>前端表单不暴露裸 Cron 文本输入，而是由 {@code CronSchedulePicker} 维护结构化日程状态，
 * 再序列化为后端权威接收的 5 段表达式；编辑已有任务时再反向解析回可视化控件。</p>
 */

export type CronScheduleFrequency = 'weekdays' | 'daily' | 'weekly' | 'monthly' | 'hourly';
export type CronMeridiem = 'AM' | 'PM';

export interface CronScheduleModel {
  frequency: CronScheduleFrequency;
  /** 24 小时制小时（0-23）。 */
  hour: number;
  /** 分钟（0-59）。 */
  minute: number;
  /** 周几（0=周日, 1=周一 ... 6=周六），仅 `weekly` 使用。 */
  weekdays: number[];
  /** 每月第几日（1-31），仅 `monthly` 使用。 */
  monthDay: number;
}

/** 界面展示与序列化统一按「周一 → 周日」排序。 */
export const CRON_WEEKDAY_ORDER = [1, 2, 3, 4, 5, 6, 0] as const;

export const DEFAULT_CRON_EXPRESSION = '0 9 * * 1-5';

export function defaultCronSchedule(): CronScheduleModel {
  return {
    frequency: 'weekdays',
    hour: 9,
    minute: 0,
    weekdays: [1, 3, 5],
    monthDay: 1,
  };
}

function clampInt(value: number, min: number, max: number, fallback: number): number {
  if (!Number.isFinite(value)) return fallback;
  return Math.min(max, Math.max(min, Math.round(value)));
}

export function to12Hour(hour24: number): {hour12: number; meridiem: CronMeridiem} {
  const h = clampInt(hour24, 0, 23, 9);
  if (h === 0) return {hour12: 12, meridiem: 'AM'};
  if (h < 12) return {hour12: h, meridiem: 'AM'};
  if (h === 12) return {hour12: 12, meridiem: 'PM'};
  return {hour12: h - 12, meridiem: 'PM'};
}

export function to24Hour(hour12: number, meridiem: CronMeridiem): number {
  const h = clampInt(hour12, 1, 12, 9);
  if (meridiem === 'AM') return h === 12 ? 0 : h;
  return h === 12 ? 12 : h + 12;
}

/** 将结构化日程状态序列化为标准 5 段 Cron 表达式（分 时 日 月 周）。 */
export function serializeCronSchedule(model: CronScheduleModel): string {
  const minute = clampInt(model.minute, 0, 59, 0);
  const hour = clampInt(model.hour, 0, 23, 9);
  switch (model.frequency) {
    case 'hourly':
      return `${minute} * * * *`;
    case 'daily':
      return `${minute} ${hour} * * *`;
    case 'weekdays':
      return `${minute} ${hour} * * 1-5`;
    case 'weekly': {
      const normalized = Array.from(
        new Set(
          (model.weekdays.length ? model.weekdays : [1])
            .map(d => (d === 7 ? 0 : clampInt(d, 0, 6, 1))),
        ),
      ).sort(
        (a, b) =>
          CRON_WEEKDAY_ORDER.indexOf(a as (typeof CRON_WEEKDAY_ORDER)[number])
          - CRON_WEEKDAY_ORDER.indexOf(b as (typeof CRON_WEEKDAY_ORDER)[number]),
      );
      return `${minute} ${hour} * * ${normalized.join(',')}`;
    }
    case 'monthly': {
      const day = clampInt(model.monthDay, 1, 31, 1);
      return `${minute} ${hour} ${day} * *`;
    }
  }
}

/**
 * 将标准 5 段 Cron 表达式反解析为结构化日程状态。
 *
 * <p>无法无损映射到可视化模式的复杂表达式（如步长、多小时段）返回 {@code null}，
 * 由调用方保留原始表达式不覆盖。</p>
 */
export function parseCronExpression(expression: string | null | undefined): CronScheduleModel | null {
  const raw = (expression ?? '').trim();
  if (!raw) return null;
  const parts = raw.split(/\s+/);
  if (parts.length !== 5) return null;

  const [minStr, hourStr, domStr, monthStr, dowStr] = parts;
  if (monthStr !== '*' || !/^\d{1,2}$/.test(minStr)) return null;
  const minute = Number(minStr);
  if (!Number.isInteger(minute) || minute < 0 || minute > 59) return null;

  if (hourStr === '*' && domStr === '*' && dowStr === '*') {
    return {
      frequency: 'hourly',
      hour: 9,
      minute,
      weekdays: [1, 3, 5],
      monthDay: 1,
    };
  }

  if (!/^\d{1,2}$/.test(hourStr)) return null;
  const hour = Number(hourStr);
  if (!Number.isInteger(hour) || hour < 0 || hour > 23) return null;

  if (domStr === '*' && dowStr === '*') {
    return {
      frequency: 'daily',
      hour,
      minute,
      weekdays: [1, 3, 5],
      monthDay: 1,
    };
  }

  if (domStr === '*' && (dowStr === '1-5' || dowStr.toUpperCase() === 'MON-FRI')) {
    return {
      frequency: 'weekdays',
      hour,
      minute,
      weekdays: [1, 2, 3, 4, 5],
      monthDay: 1,
    };
  }

  if (domStr === '*' && /^[0-7](,[0-7])*$/.test(dowStr)) {
    const weekdays = Array.from(
      new Set(dowStr.split(',').map(token => (Number(token) === 7 ? 0 : Number(token)))),
    ).sort(
      (a, b) =>
        CRON_WEEKDAY_ORDER.indexOf(a as (typeof CRON_WEEKDAY_ORDER)[number])
        - CRON_WEEKDAY_ORDER.indexOf(b as (typeof CRON_WEEKDAY_ORDER)[number]),
    );
    return {
      frequency: 'weekly',
      hour,
      minute,
      weekdays,
      monthDay: 1,
    };
  }

  if (dowStr === '*' && /^\d{1,2}$/.test(domStr)) {
    const monthDay = Number(domStr);
    if (monthDay >= 1 && monthDay <= 31) {
      return {
        frequency: 'monthly',
        hour,
        minute,
        weekdays: [1, 3, 5],
        monthDay,
      };
    }
  }

  return null;
}
