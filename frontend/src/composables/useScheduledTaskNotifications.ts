import {onScopeDispose, ref, type Ref} from 'vue';
import {useApplicationSessionStore} from '../stores/applicationSessionStore';
import type {ScheduledTaskNotificationEvent} from '../types/scheduledTask';
import {
  DEFAULT_SCHEDULED_NOTICE_LIMIT,
  ScheduledTaskNoticeFeed,
  toScheduledTaskNoticeCard,
  type ScheduledTaskNoticeCard,
} from '../utils/scheduledTaskNotifications';

/** 订阅应用级全局 SSE 的定时任务执行通知，供活跃会话浮层展示与点击直达审计（仅手动关闭或上限淘汰）。 */
export function useScheduledTaskNotifications() {
  const feed = new ScheduledTaskNoticeFeed(DEFAULT_SCHEDULED_NOTICE_LIMIT);
  const cards: Ref<ScheduledTaskNoticeCard[]> = ref([]);
  const applicationSessions = useApplicationSessionStore();

  const sync = (): void => {
    cards.value = feed.list();
  };

  const accept = (event: ScheduledTaskNotificationEvent, now: number = Date.now()): boolean => {
    const card = toScheduledTaskNoticeCard(event, now);
    if (!card) return false;
    if (feed.push(card)) {
      sync();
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
  });

  return { cards, accept, dismiss, clear };
}
