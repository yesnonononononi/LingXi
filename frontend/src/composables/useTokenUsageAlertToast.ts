import {onScopeDispose} from 'vue';
import {t, useI18n} from '../i18n';
import {useApplicationSessionStore} from '../stores/applicationSessionStore';
import {toast} from './useToast';
import {formatCompactCount} from '../utils/tokenUsageFormat';

const ALERT_TOAST_DURATION_MS = 6000;

/**
 * 订阅应用级全局 SSE 的单日 Token 超限提醒，按 eventId 去重后弹出全局提示。
 */
export function useTokenUsageAlertToast(): void {
  const applicationSessions = useApplicationSessionStore();
  const {locale} = useI18n();
  const seenEventIds = new Set<string>();

  const unsubscribe = applicationSessions.onTokenUsageAlert((event) => {
    if (!event || !event.eventId || seenEventIds.has(event.eventId)) {
      return;
    }
    seenEventIds.add(event.eventId);
    const used = formatCompactCount(event.todayTokens, locale.value);
    const threshold = formatCompactCount(event.thresholdTokens, locale.value);
    toast(
      t('settings.profile.alertToast', {used, threshold}),
      'info',
      ALERT_TOAST_DURATION_MS,
    );
  });

  onScopeDispose(() => {
    unsubscribe();
  });
}
