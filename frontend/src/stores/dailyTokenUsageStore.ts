import {defineStore} from 'pinia';
import {ref} from 'vue';
import {DailyTokenUsageAPI} from '../services/stats';
import {isOk} from '../utils/api';
import {t} from '../i18n';
import type {DailyTokenUsageVO} from '../types/dailyTokenUsage';
import type {TokenUsageStatsQueryParams} from '../types/tokenUsage';

function buildCacheKey(params?: TokenUsageStatsQueryParams): string {
  const year = params?.year ?? '';
  const includeAutomation = params?.includeAutomation === undefined ? '' : String(params.includeAutomation);
  const timeZone = params?.timeZone ?? '';
  return `${year}|${includeAutomation}|${timeZone}`;
}

/**
 * DailyTokenUsageStore：热力图数据的唯一入口。
 *
 * <p>支持按口径（year / includeAutomation / timeZone）缓存最新一份结果，
 * 切换口径或点刷新时自动失效重取，并用请求序号防并发乱序覆盖。</p>
 */
export const useDailyTokenUsageStore = defineStore('dailyTokenUsage', () => {
  const series = ref<DailyTokenUsageVO | null>(null);
  const loading = ref(false);
  const errorMsg = ref('');

  let lastCacheKey = '';
  let sequence = 0;
  let inFlight: AbortController | null = null;

  const fetchSeries = async (
    force = false,
    params?: TokenUsageStatsQueryParams,
  ): Promise<DailyTokenUsageVO | null> => {
    const key = buildCacheKey(params);
    if (!force && series.value && key === lastCacheKey) {
      errorMsg.value = '';
      return series.value;
    }

    sequence += 1;
    const current = sequence;
    inFlight?.abort();
    const controller = new AbortController();
    inFlight = controller;
    loading.value = true;
    errorMsg.value = '';
    try {
      const result = await DailyTokenUsageAPI.dailyTokens(params, controller.signal);
      if (current !== sequence) {
        return null;
      }
      if (!isOk(result.code) || !result.data) {
        errorMsg.value = t('activity.loadFailed');
        return null;
      }
      series.value = result.data;
      lastCacheKey = key;
      return result.data;
    } catch (error) {
      if (current !== sequence) {
        return null;
      }
      console.error('[dailyTokenUsageStore] 加载每日 Token 用量失败:', error);
      errorMsg.value = t('activity.loadFailed');
      return null;
    } finally {
      if (current === sequence) {
        loading.value = false;
        inFlight = null;
      }
    }
  };

  /** 丢弃缓存（切换数据目录或统计口径变更后复用）。 */
  const reset = (): void => {
    sequence += 1;
    inFlight?.abort();
    inFlight = null;
    series.value = null;
    lastCacheKey = '';
    errorMsg.value = '';
    loading.value = false;
  };

  return {series, loading, errorMsg, fetchSeries, reset};
});
