import {onMounted, onUnmounted, ref, type Ref} from 'vue';
import {TokenUsageStatsAPI} from '../services/stats';
import {isOk} from '../utils/api';
import {t} from '../i18n';
import type {TokenUsageStatsQueryParams, TokenUsageSummaryVO} from '../types/tokenUsage';

export interface TokenUsageSummaryOptions {
  autoLoad?: boolean;
  getParams?: () => TokenUsageStatsQueryParams | undefined;
}

export interface TokenUsageSummaryState {
  summary: Ref<TokenUsageSummaryVO | null>;
  loading: Ref<boolean>;
  errorMsg: Ref<string>;
  reload: (overrideParams?: TokenUsageStatsQueryParams) => Promise<void>;
}

export function useTokenUsageSummary(options: TokenUsageSummaryOptions = {}): TokenUsageSummaryState {
  const autoLoad = options.autoLoad ?? true;
  const summary = ref<TokenUsageSummaryVO | null>(null);
  const loading = ref(false);
  const errorMsg = ref('');

  let sequence = 0;
  let inFlight: AbortController | null = null;

  const reload = async (overrideParams?: TokenUsageStatsQueryParams): Promise<void> => {
    sequence += 1;
    const current = sequence;
    inFlight?.abort();
    const controller = new AbortController();
    inFlight = controller;
    loading.value = true;
    errorMsg.value = '';
    try {
      const params = overrideParams ?? options.getParams?.();
      const result = await TokenUsageStatsAPI.summary(params, controller.signal);
      if (current !== sequence) {
        return;
      }
      if (!isOk(result.code) || !result.data) {
        errorMsg.value = t('settings.profile.loadFailed');
        return;
      }
      summary.value = result.data;
    } catch (error) {
      if (current !== sequence) {
        return;
      }
      console.error('[useTokenUsageSummary] 加载累计用量失败:', error);
      errorMsg.value = t('settings.profile.loadFailed');
    } finally {
      if (current === sequence) {
        loading.value = false;
        inFlight = null;
      }
    }
  };

  if (autoLoad) {
    onMounted(() => {
      void reload();
    });
  }

  // 卸载后到达的响应不再有意义：先让序号失效，再中断请求，避免把错误文案写进已销毁的视图。
  onUnmounted(() => {
    sequence += 1;
    inFlight?.abort();
    inFlight = null;
  });

  return {summary, loading, errorMsg, reload};
}
