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

export interface UseScheduledTaskNotificationsOptions {
  ttlMs?: number;
  limit?: number;
}

/** 订阅应用级全局 SSE 的定时任务执行通知，供活跃会话浮层展示与点击直达审计。 */
export function useScheduledTaskNotifications(options: UseScheduledTaskNotificationsOptions = {}) {
  const ttlMs = options.ttlMs ?? DEFAULT_SCHEDULED_NOTICE_TTL_MS;
  const feed = new ScheduledTaskNoticeFeed(options.limit ?? DEFAULT_SCHEDULED_NOTICE_LIMIT);
  const cards: Ref<ScheduledTaskNoticeCard[]> = ref([]);
  const timers = new Set<ReturnType<typeof setTimeout>>();
  const applicationSessions = useApplicationSessionStore();

  const sync = (): void => {
    cards.value = feed.list();
  };

  const accept = (event: ScheduledTaskNotificationEvent, now: number = Date.now()): boolean => {
    const card = toScheduledTaskNoticeCard(event, now);
    if (!card) return false;
    if (feed.push(card)) {
      sync();
      const timer = setTimeout(() => {
        timers.delete(timer);
        feed.expire(Date.now(), ttlMs);
        sync();
      }, ttlMs);
      timers.add(timer);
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
    for (const timer of timers) clearTimeout(timer);
    timers.clear();
  });

  return { cards, accept, dismiss, clear };
}
