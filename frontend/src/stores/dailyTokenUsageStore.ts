import {defineStore} from 'pinia';
import {ref} from 'vue';
import {DailyTokenUsageAPI} from '../services/stats';
import {isOk} from '../utils/api';
import {t} from '../i18n';
import type {DailyTokenUsageVO} from '../types/dailyTokenUsage';

/**
 * DailyTokenUsageStore：热力图数据的唯一入口。
 *
 * <p><b>为什么缓存只有一格</b>：口径与窗口都唯一（Token 用量 + 今年），所以「缓存键」
 * 这个维度整个消失了。曾经它是 `year|metric|tz`，因为那三个参数都能变；现在变不了，
 * 再维护一个 Map 只是给自己留一个「键拼错了就永远命中不到」的坑。</p>
 *
 * <p><b>为什么还要请求序号</b>：点「刷新」时前后两个请求并发，先发的可能后到。
 * 只让最后一次请求落地，避免界面被过期响应覆盖。</p>
 */
export const useDailyTokenUsageStore = defineStore('dailyTokenUsage', () => {
  const series = ref<DailyTokenUsageVO | null>(null);
  const loading = ref(false);
  const errorMsg = ref('');

  let sequence = 0;
  let inFlight: AbortController | null = null;

  /**
   * 取今年的每日用量。
   *
   * @param force 跳过缓存强制重取（用户手动点刷新时用）。
   * @returns 数据；失败或请求过期时返回 null。
   */
  const fetchSeries = async (force = false): Promise<DailyTokenUsageVO | null> => {
    if (!force && series.value) {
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
      const result = await DailyTokenUsageAPI.dailyTokens(controller.signal);
      if (current !== sequence) {
        return null;
      }
      if (!isOk(result.code) || !result.data) {
        errorMsg.value = t('activity.loadFailed');
        return null;
      }
      series.value = result.data;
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

  /** 丢弃缓存（切换数据目录后复用，避免看到上一份库的统计）。 */
  const reset = (): void => {
    sequence += 1;
    inFlight?.abort();
    inFlight = null;
    series.value = null;
    errorMsg.value = '';
    loading.value = false;
  };

  return {series, loading, errorMsg, fetchSeries, reset};
});
