/**
 * 「今年每日 Token 用量」的组合式状态：取数 + 加载/错误状态。
 *
 * <p><b>为什么必须抽出来</b>：活动热力图有两个入口——独立页面 `/activity` 和设置里的
 * 「用户资料」tab。取数、缓存、错误态如果两边各写一份，哪天接口或缓存口径改了，
 * 只有一处会被改到，另一处继续用旧行为，而且这种不一致没人会主动去测。</p>
 *
 * <p><b>为什么这里不导出 layout / dayUsages / thresholds</b>：这三个曾经在这里派生过一份，
 * 但真正的消费者是面板组件（它需要按聚合档位重算取值与分档）。同一个阈值算两遍，
 * 就会出现「图按 A 分档、浮层按 B 解释」的时机——派生只留一处：{@code ActivityHeatmapPanel}。
 * 这里只管「数据到没到」。</p>
 *
 * <p><b>为什么没有年份</b>：窗口固定为今年（不是滑动 12 个月）。日历热力图的横轴是月份，
 * 窗口一滑动，「上个月」在图上就换了位置，跨天没法对比同一张图。参数收掉之后，
 * 年份导航组件也一并消失——没有可选年份，就不需要一个用来选年份的控件。</p>
 */

import {computed, onMounted, ref, type ComputedRef, type Ref} from 'vue';
import {useDailyTokenUsageStore} from '../stores/dailyTokenUsageStore';
import type {DailyTokenUsageVO} from '../types/dailyTokenUsage';

export interface DailyTokenUsageOptions {
  /** 挂载时是否自动取数，默认 true。视觉基线等静态场景可关掉。 */
  autoLoad?: boolean;
}

export interface DailyTokenUsageState {
  series: Ref<DailyTokenUsageVO | null>;
  loading: ComputedRef<boolean>;
  errorMsg: ComputedRef<string>;
  /** 重新取数（`force` 跳过缓存，供「刷新」按钮使用）。 */
  reload: (force?: boolean) => void;
}

/**
 * @param options 是否自动取数。
 * @returns 取数状态与重载入口。
 */
export function useDailyTokenUsage(options: DailyTokenUsageOptions = {}): DailyTokenUsageState {
  const autoLoad = options.autoLoad ?? true;
  const store = useDailyTokenUsageStore();
  const series = ref<DailyTokenUsageVO | null>(null);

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
    loading,
    errorMsg,
    reload,
  };
}
