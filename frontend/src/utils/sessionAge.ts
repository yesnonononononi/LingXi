import { t } from '../i18n';
import { parseTimestamp } from './time';

/**
 * 侧栏会话行的「距今天数」文案（相对 {@code session.updatedAt}，即会话多久没动过）。
 *
 * <p>收敛原因：亮色自绘行与暗色 {@code BranchedMenu} 行是两条渲染路径，分档规则写在两边
 * 必然分叉；这里给出唯一实现，两个入口只负责摆放。</p>
 *
 * <p>分档口径：今天 / N 天（&lt;30）/ N 个月（&lt;365，按 30 天一个月）/ N 年。粗粒度是有意的
 * ——侧栏只需要一眼看出「这条是很久以前的了」，精确到天的差异在 260px 宽的侧栏里没有价值。</p>
 *
 * @param value 会话更新时间（ISO 字符串或毫秒时间戳）
 * @param now   当前时间，便于单测固定时钟；缺省取系统时间
 * @returns 展示文案；时间缺失或解析不出时返回 null（展示层留空占位，见 SessionAgeBadge）
 */
export function formatSessionAge(value: unknown, now: number = Date.now()): string | null {
  const ts = parseTimestamp(value);
  if (ts === null) return null;
  // 按本地零点算日历天差：昨晚 23:50 的会话在 00:10 仍算「今天」之外的一天，
  // 用毫秒差会把它显示成「今天」而把 24 小时前的显示成「1 天」，口径随查看时刻漂移。
  const days = Math.round((startOfLocalDay(now) - startOfLocalDay(ts)) / 86_400_000);
  if (days <= 0) return t('chat.sidebar.ageToday');
  if (days < 30) return t('chat.sidebar.ageDays', { count: days });
  if (days < 365) return t('chat.sidebar.ageMonths', { count: Math.floor(days / 30) });
  return t('chat.sidebar.ageYears', { count: Math.floor(days / 365) });
}

/** 本地时区当天零点的时间戳。 */
function startOfLocalDay(value: number): number {
  const date = new Date(value);
  date.setHours(0, 0, 0, 0);
  return date.getTime();
}
