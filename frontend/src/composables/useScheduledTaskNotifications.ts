import {onScopeDispose, ref, type Ref} from 'vue';
import {useApplicationSessionStore} from '../stores/applicationSessionStore';
import type {ScheduledTaskNotificationEvent} from '../types/scheduledTask';
import {
  DEFAULT_SCHEDULED_NOTICE_LIMIT,
  DEFAULT_SCHEDULED_NOTICE_TTL_MS,
  ScheduledTaskNoticeFeed,
  toScheduledTaskNoticeCard,
  type ScheduledTaskNoticeCard,
} from '../utils/scheduledTaskNotifications';

/** 订阅应用级全局 SSE 的定时任务执行通知，供活跃会话浮层展示与点击直达审计。 */
export function useScheduledTaskNotifications() {
  const ttlMs = DEFAULT_SCHEDULED_NOTICE_TTL_MS;
  const feed = new ScheduledTaskNoticeFeed(DEFAULT_SCHEDULED_NOTICE_LIMIT);
  const cards: Ref<ScheduledTaskNoticeCard[]> = ref([]);
  let sweepTimer: ReturnType<typeof setTimeout> | null = null;
  const applicationSessions = useApplicationSessionStore();

  const sync = (): void => {
    cards.value = feed.list();
  };

  /**
   * 只维持一个清理定时器：所有卡片的寿命都是同一个 TTL，每卡一个 timer 毫无必要，
   * 且 20 秒窗口里连发十几条时那是一堆同时到期的定时器。
   * 扫完还有存活卡片就再排一轮 —— 新卡比旧卡晚到期，下一轮自然清掉它。
   */
  const scheduleSweep = (): void => {
    if (sweepTimer !== null) return;
    sweepTimer = setTimeout(() => {
      sweepTimer = null;
      feed.expire(Date.now(), ttlMs);
      sync();
      if (feed.list().length) scheduleSweep();
    }, ttlMs);
  };

  const accept = (event: ScheduledTaskNotificationEvent, now: number = Date.now()): boolean => {
    const card = toScheduledTaskNoticeCard(event, now);
    if (!card) return false;
    if (feed.push(card)) {
      sync();
      scheduleSweep();
    }
    return true;
  };

  const dismiss = (id: string): void => {
    feed.dismiss(id);
    sync();
  };

  const clear = (): void => {
    feed.clear();
    sync();
  };

  const unsubscribe = applicationSessions.onScheduledTaskEvent(event => {
    accept(event);
  });

  onScopeDispose(() => {
    unsubscribe();
    if (sweepTimer !== null) {
      clearTimeout(sweepTimer);
      sweepTimer = null;
    }
  });

  return { cards, accept, dismiss, clear };
}
