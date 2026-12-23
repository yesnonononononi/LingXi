import {computed, type ComputedRef, onMounted, ref, type Ref} from 'vue';
import {useDailyTokenUsageStore} from '../stores/dailyTokenUsageStore';
import type {DailyTokenUsageVO} from '../types/dailyTokenUsage';
import type {TokenUsageStatsQueryParams} from '../types/tokenUsage';

export interface DailyTokenUsageOptions {
  /** 挂载时是否自动取数，默认 true。视觉基线等静态场景可关掉。 */
  autoLoad?: boolean;
  /** 可选口径参数提供器。 */
  getParams?: () => TokenUsageStatsQueryParams | undefined;
}

export interface DailyTokenUsageState {
  series: Ref<DailyTokenUsageVO | null>;
  loading: ComputedRef<boolean>;
  errorMsg: ComputedRef<string>;
  /** 重新取数（`force` 跳过缓存，供「刷新」按钮或口径切换使用）。 */
  reload: (force?: boolean, overrideParams?: TokenUsageStatsQueryParams) => void;
}

export function useDailyTokenUsage(options: DailyTokenUsageOptions = {}): DailyTokenUsageState {
  const autoLoad = options.autoLoad ?? true;
  const store = useDailyTokenUsageStore();
  const series = ref<DailyTokenUsageVO | null>(null);

  const loading = computed(() => store.loading);
  const errorMsg = computed(() => store.errorMsg);

  const reload = (force = true, overrideParams?: TokenUsageStatsQueryParams): void => {
    void (async () => {
      const params = overrideParams ?? options.getParams?.();
      const next = await store.fetchSeries(force, params);
      if (next) {
        series.value = next;
      }
    })();
  };

  if (autoLoad) {
    onMounted(() => {
      reload(false);
    });
  }

  return {
    series,
    loading,
    errorMsg,
    reload,
  };
}
