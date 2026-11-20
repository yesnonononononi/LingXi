/**
 * 「某一年活动数据」的组合式状态：年份选择 + 取数 + 派生布局。
 *
 * <p><b>为什么必须抽出来</b>：活动热力图现在有两个入口——独立页面 `/activity` 和设置里的
 * 「用户资料」tab。如果两边各写一份「算年份列表 → fetchYear → buildHeatmapLayout →
 * buildDayCountIndex → resolveHeatmapThresholds」，那么哪天口径（时区、分档、年份跨度）
 * 改了，只有一处会被改到，另一处继续显示旧口径的图，而且这种不一致没人会主动去测。</p>
 *
 * <p>这里只做状态编排，不做任何日期运算：排周历仍然只发生在
 * {@link buildHeatmapLayout} 这些纯函数里。</p>
 */

import {computed, onMounted, ref, watch, type ComputedRef, type Ref} from 'vue';
import {
  buildDayCountIndex,
  buildHeatmapLayout,
  formatTzOffsetLabel,
  resolveHeatmapThresholds,
} from '../utils/activityHeatmap';
import {useActivityStatsStore} from '../stores/activityStatsStore';
import type {ActivityMetric, DailyActivityVO} from '../types/activityStats';

/** 年份跨度：5 年足够覆盖本地库的常见使用周期，再多就成噪音。 */
const DEFAULT_YEAR_SPAN = 5;
const DEFAULT_METRIC: ActivityMetric = 'user_message';

export interface ActivityYearOptions {
  /** 统计口径，默认提问次数。二期换口径只传这里，不动界面。 */
  metric?: ActivityMetric;
  /** 年份列表跨度（含当年），默认 5 年。 */
  yearSpan?: number;
  /** 挂载时是否自动取数，默认 true。视觉基线等静态场景可关掉。 */
  autoLoad?: boolean;
}

export interface ActivityYearState {
  /** 可选年份（降序，首项为当年）。 */
  years: readonly number[];
  year: Ref<number>;
  activity: Ref<DailyActivityVO | null>;
  loading: ComputedRef<boolean>;
  errorMsg: ComputedRef<string>;
  total: ComputedRef<number>;
  /** 形如 `UTC+8`，界面必须标出来——这张图的正确性完全依赖它。 */
  tzHint: ComputedRef<string>;
  layout: ComputedRef<ReturnType<typeof buildHeatmapLayout>>;
  dayCounts: ComputedRef<ReadonlyMap<string, number>>;
  thresholds: ComputedRef<readonly number[]>;
  selectYear: (value: number) => void;
  /** 重新取数（`force` 跳过缓存，供「刷新」按钮使用）。 */
  reload: (force?: boolean) => void;
}

/**
 * @param options 口径、年份跨度与是否自动取数。
 * @returns 年份状态与派生根图数据。
 */
export function useActivityYear(options: ActivityYearOptions = {}): ActivityYearState {
  const metric = options.metric ?? DEFAULT_METRIC;
  const yearSpan = options.yearSpan ?? DEFAULT_YEAR_SPAN;
  const autoLoad = options.autoLoad ?? true;

  const store = useActivityStatsStore();
  const thisYear = new Date().getFullYear();
  const years: readonly number[] = Array.from(
    {length: yearSpan + 1},
    (_unused, index) => thisYear - index,
  );
  const year = ref<number>(thisYear);
  const activity = ref<DailyActivityVO | null>(null);

  const layout = computed(() => buildHeatmapLayout(year.value));
  const dayCounts = computed(() => buildDayCountIndex(activity.value?.days ?? []));
  const thresholds = computed(() => resolveHeatmapThresholds(
    (activity.value?.days ?? []).map((entry) => entry.count),
  ));
  const total = computed(() => activity.value?.total ?? 0);
  const loading = computed(() => store.loading);
  const errorMsg = computed(() => store.errorMsg);
  const tzHint = computed(() => formatTzOffsetLabel(
    activity.value?.tzOffsetMinutes ?? store.tzOffsetMinutes,
  ));

  const load = async (force = false): Promise<void> => {
    activity.value = await store.fetchYear(year.value, metric, force);
  };

  const selectYear = (value: number): void => {
    year.value = value;
  };

  const reload = (force = true): void => {
    void load(force);
  };

  watch(year, () => {
    void load();
  });

  if (autoLoad) {
    onMounted(() => {
      void load();
    });
  }

  return {
    years,
    year,
    activity,
    loading,
    errorMsg,
    total,
    tzHint,
    layout,
    dayCounts,
    thresholds,
    selectYear,
    reload,
  };
}
