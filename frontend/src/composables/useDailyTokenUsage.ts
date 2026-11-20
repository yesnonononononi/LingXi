/**
 * 「今年每日 Token 用量」的组合式状态：取数 + 派生布局。
 *
 * <p><b>为什么必须抽出来</b>：活动热力图有两个入口——独立页面 `/activity` 和设置里的
 * 「用户资料」tab。如果两边各写一份「fetchSeries → buildHeatmapLayout → buildDayUsageIndex →
 * resolveHeatmapThresholds」，那么哪天口径（分档、窗口、格式化）改了，只有一处会被改到，
 * 另一处继续显示旧口径的图，而且这种不一致没人会主动去测。</p>
 *
 * <p><b>为什么没有年份</b>：窗口固定为今年（不是滑动 12 个月）。日历热力图的横轴是月份，
 * 窗口一滑动，「上个月」在图上就换了位置，跨天没法对比同一张图。参数收掉之后，
 * 年份导航组件也一并消失——没有可选年份，就不需要一个用来选年份的控件。</p>
 *
 * <p>这里只做状态编排，不做任何日期运算：排周历仍然只发生在
 * {@link buildHeatmapLayout} 这些纯函数里。</p>
 */

import {computed, onMounted, ref, type ComputedRef, type Ref} from 'vue';
import {
  buildDayUsageIndex,
  buildHeatmapLayout,
  resolveHeatmapThresholds,
} from '../utils/activityHeatmap';
import {useDailyTokenUsageStore} from '../stores/dailyTokenUsageStore';
import type {DailyTokenUsageVO} from '../types/dailyTokenUsage';

export interface DailyTokenUsageOptions {
  /** 挂载时是否自动取数，默认 true。视觉基线等静态场景可关掉。 */
  autoLoad?: boolean;
}

export interface DailyTokenUsageState {
  series: Ref<DailyTokenUsageVO | null>;
  /** 窗口年份：后端回传，排周历要用它，不能拿前端时钟去猜。 */
  year: ComputedRef<number>;
  loading: ComputedRef<boolean>;
  errorMsg: ComputedRef<string>;
  totalTokens: ComputedRef<number>;
  layout: ComputedRef<ReturnType<typeof buildHeatmapLayout>>;
  dayUsages: ComputedRef<ReadonlyMap<string, number>>;
  thresholds: ComputedRef<readonly number[]>;
  /** 重新取数（`force` 跳过缓存，供「刷新」按钮使用）。 */
  reload: (force?: boolean) => void;
}

/**
 * @param options 是否自动取数。
 * @returns 取数状态与派生热力图数据。
 */
export function useDailyTokenUsage(options: DailyTokenUsageOptions = {}): DailyTokenUsageState {
  const autoLoad = options.autoLoad ?? true;
  const store = useDailyTokenUsageStore();
  const series = ref<DailyTokenUsageVO | null>(null);

  const year = computed(() => series.value?.year ?? new Date().getFullYear());
  const layout = computed(() => buildHeatmapLayout(year.value));
  const dayUsages = computed(() => buildDayUsageIndex(series.value?.days ?? []));
  const thresholds = computed(() => resolveHeatmapThresholds(
    (series.value?.days ?? []).map((entry) => entry.tokens),
  ));
  const totalTokens = computed(() => series.value?.totalTokens ?? 0);
  const loading = computed(() => store.loading);
  const errorMsg = computed(() => store.errorMsg);

  const reload = (force = true): void => {
    void (async () => {
      series.value = await store.fetchSeries(force);
    })();
  };

  if (autoLoad) {
    onMounted(() => {
      reload(false);
    });
  }

  return {
    series,
    year,
    loading,
    errorMsg,
    totalTokens,
    layout,
    dayUsages,
    thresholds,
    reload,
  };
}
