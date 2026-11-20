import {defineStore} from 'pinia';
import {ref} from 'vue';
import {ActivityStatsAPI} from '../services/stats';
import {isOk} from '../utils/api';
import {resolveTzOffsetMinutes} from '../utils/activityHeatmap';
import {t} from '../i18n';
import type {ActivityMetric, DailyActivityVO} from '../types/activityStats';

/**
 * ActivityStatsStore：活动热力图数据的唯一入口。
 *
 * <p><b>为什么要有缓存</b>：年份切换是最高频操作，翻回去看 2023 还要再发一次全表聚合没有道理。
 * 缓存键带上时区偏移——用户跨时区/改系统时区后"同一年"其实是另一批数据，
 * 只用年份做键会把旧时区的结果当成新时区的真值返回。</p>
 *
 * <p><b>为什么要有请求序号</b>：连续点两次年份时两个请求并发，先发的可能后到。
 * 只让最后一次请求落地，避免界面被过期响应覆盖。</p>
 */
export const useActivityStatsStore = defineStore('activityStats', () => {
  const data = ref<Record<string, DailyActivityVO>>({});
  const loading = ref(false);
  const errorMsg = ref('');
  /** 最近一次成功响应的时区偏移，用于界面提示"数据按哪个时区切天"。 */
  const tzOffsetMinutes = ref<number>(resolveTzOffsetMinutes());

  let sequence = 0;
  let inFlight: AbortController | null = null;

  const cacheKey = (year: number, metric: ActivityMetric, tz: number): string => `${year}|${metric}|${tz}`;

  /**
   * 取某一年的数据。
   *
   * @param year   查询年份。
   * @param metric 统计口径。
   * @param force  跳过缓存强制重取（用户手动点刷新时用）。
   * @returns 命中的数据；失败或请求过期时返回 null。
   */
  const fetchYear = async (
    year: number,
    metric: ActivityMetric = 'user_message',
    force = false,
  ): Promise<DailyActivityVO | null> => {
    const tz = resolveTzOffsetMinutes();
    const key = cacheKey(year, metric, tz);
    if (!force) {
      const cached = data.value[key];
      if (cached) {
        errorMsg.value = '';
        return cached;
      }
    }

    sequence += 1;
    const current = sequence;
    inFlight?.abort();
    const controller = new AbortController();
    inFlight = controller;
    loading.value = true;
    errorMsg.value = '';
    try {
      const result = await ActivityStatsAPI.dailyActivity({
        year,
        metric,
        tzOffsetMinutes: tz,
        signal: controller.signal,
      });
      if (current !== sequence) {
        return null;
      }
      if (!isOk(result.code) || !result.data) {
        errorMsg.value = t('activity.loadFailed');
        return null;
      }
      data.value = {...data.value, [key]: result.data};
      tzOffsetMinutes.value = result.data.tzOffsetMinutes;
      return result.data;
    } catch (error) {
      if (current !== sequence) {
        return null;
      }
      console.error('[activityStatsStore] 加载活动数据失败:', error);
      errorMsg.value = t('activity.loadFailed');
      return null;
    } finally {
      if (current === sequence) {
        loading.value = false;
        inFlight = null;
      }
    }
  };

  /** 丢弃全部缓存（切换数据目录后复用，避免看到上一份库的统计）。 */
  const reset = (): void => {
    sequence += 1;
    inFlight?.abort();
    inFlight = null;
    data.value = {};
    errorMsg.value = '';
    loading.value = false;
  };

  return {data, loading, errorMsg, tzOffsetMinutes, fetchYear, reset};
});
