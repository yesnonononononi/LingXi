import { t } from '../i18n';
import { parseTimestamp } from './time';

/**
 * 侧栏会话行的「多久没动过」文案（相对 {@code session.lastActivityAt}）。
 *
 * <p>收敛原因：亮色自绘行与暗色 {@code BranchedMenu} 行是两条渲染路径，分档规则写在两边
 * 必然分叉；这里给出唯一实现，两个入口只负责摆放。</p>
 *
 * <p>分档口径：N 分钟（&lt;1h）/ N 小时（&lt;24h）/ N 天（&lt;30d）/ N 个月（&lt;365d）/ N 年。
 * 最小刻度是分钟——一分钟内不动过的会话本来就没有「多久之前」可言，直接不给标签，
 * 侧栏因此不需要秒级刷新。</p>
 *
 * <p><b>按毫秒差算，不按日历天差</b>：侧栏要的是相对时长，昨晚 23:50 的会话在今早 01:00 应显示
 * 「1小时」而不是「1天」；按日历天切档会让同一段时长在零点前后给出两个答案。</p>
 *
 * @param value 会话最后活动时间（ISO 字符串或毫秒时间戳）
 * @param now   当前时间，便于单测固定时钟；缺省取系统时间
 * @returns 展示文案；时间缺失、解析不出、或距今不足一分钟时返回 null（展示层不渲染该标签）
 */
export function formatSessionAge(value: unknown, now: number = Date.now()): string | null {
  const ts = parseTimestamp(value);
  if (ts === null) return null;
  // 未来时间（时钟漂移 / 服务端时钟略快）按 0 处理，不出现「-3分钟」这种读数
  const elapsed = Math.max(0, now - ts);
  if (elapsed < 60_000) return null;
  if (elapsed < 3_600_000) return t('chat.sidebar.ageMinutes', { count: Math.floor(elapsed / 60_000) });
  if (elapsed < 86_400_000) return t('chat.sidebar.ageHours', { count: Math.floor(elapsed / 3_600_000) });
  const days = Math.floor(elapsed / 86_400_000);
  if (days < 30) return t('chat.sidebar.ageDays', { count: days });
  if (days < 365) return t('chat.sidebar.ageMonths', { count: Math.floor(days / 30) });
  return t('chat.sidebar.ageYears', { count: Math.floor(days / 365) });
}
