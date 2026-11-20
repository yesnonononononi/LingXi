<script setup lang="ts">
/**
 * 活动热力图页面。
 *
 * <p>职责只有三件：选年份、取数据、把数据交给纯函数算出的布局去渲染。
 * 日期排布（{@link buildHeatmapLayout}）、分档（{@link resolveHeatmapThresholds}）都在纯函数层，
 * 这里出现任何日期运算就说明分层被破坏了。</p>
 */

import {computed, onMounted, ref, watch} from 'vue';
import {useRouter} from 'vue-router';
import {t} from '../../i18n';
import {buildDayCountIndex, buildHeatmapLayout, resolveHeatmapThresholds} from '../../utils/activityHeatmap';
import {useActivityStatsStore} from '../../stores/activityStatsStore';
import HeatmapGrid from '../../components/stats/HeatmapGrid.vue';
import HeatmapLegend from '../../components/stats/HeatmapLegend.vue';
import HeatmapYearNav from '../../components/stats/HeatmapYearNav.vue';
import type {ActivityMetric, DailyActivityVO} from '../../types/activityStats';

/** 年份下拉跨度：5 年足够覆盖本地库的常见使用周期，再多就成噪音。 */
const YEAR_SPAN = 5;
const METRIC: ActivityMetric = 'user_message';

const router = useRouter();
const store = useActivityStatsStore();

const thisYear = new Date().getFullYear();
const years: readonly number[] = Array.from({length: YEAR_SPAN + 1}, (_unused, index) => thisYear - index);
const year = ref<number>(thisYear);

const activity = ref<DailyActivityVO | null>(null);

const layout = computed(() => buildHeatmapLayout(year.value));
const dayCounts = computed(() => buildDayCountIndex(activity.value?.days ?? []));
const thresholds = computed(() => resolveHeatmapThresholds((activity.value?.days ?? []).map((entry) => entry.count)));
const total = computed(() => activity.value?.total ?? 0);
/** 后端按本地时区切天；界面明确标出「按哪个时区」——这张图的正确性完全依赖它。 */
const tzHint = computed(() => {
  const minutes = store.tzOffsetMinutes;
  const sign = minutes < 0 ? '-' : '+';
  const hours = Math.abs(minutes) / 60;
  return `UTC${sign}${Number.isInteger(hours) ? hours : hours.toFixed(1)}`;
});

const load = async (force = false): Promise<void> => {
  activity.value = await store.fetchYear(year.value, METRIC, force);
};

const selectYear = (value: number): void => {
  year.value = value;
};

const backToChat = (): void => {
  router.push('/');
};

watch(year, () => {
  void load();
});

onMounted(() => {
  void load();
});
</script>

<template>
  <div class="min-h-screen w-screen bg-lx-canvas font-sans text-lx-primary" data-role="activity-view">
    <header class="sticky top-0 z-10 flex h-14 items-center justify-between border-b border-lx-border-subtle px-4 backdrop-blur">
      <div class="flex items-center gap-3">
        <button
          type="button"
          class="rounded-lg border border-lx-border px-3 py-1.5 text-xs text-lx-tertiary transition-colors hover:bg-lx-surface-hover hover:text-lx-primary"
          data-role="activity-back"
          @click="backToChat"
        >{{ t('activity.backToChat') }}</button>
        <h1 class="text-sm font-bold tracking-wide">{{ t('activity.title') }}</h1>
      </div>
      <button
        type="button"
        class="rounded-lg border border-lx-border px-3 py-1.5 text-xs text-lx-tertiary transition-colors hover:bg-lx-surface-hover hover:text-lx-primary disabled:cursor-not-allowed disabled:opacity-40"
        :disabled="store.loading"
        data-role="activity-refresh"
        @click="load(true)"
      >{{ t('activity.refresh') }}</button>
    </header>

    <main class="mx-auto flex max-w-5xl items-start gap-6 px-4 py-6">
      <section class="min-w-0 flex-1 rounded-xl border border-lx-border-subtle bg-lx-surface p-4">
        <div class="mb-3 flex items-baseline justify-between gap-3">
          <div>
            <p class="text-sm font-medium text-lx-primary" data-role="activity-summary">
              {{ total > 0 ? t('activity.summary', {count: total}) : t('activity.summaryEmpty') }}
            </p>
            <p class="mt-1 text-lx-fs-sm text-lx-faint">
              {{ t('activity.subtitle') }} · {{ tzHint }}
            </p>
          </div>
          <span class="shrink-0 text-lx-fs-sm text-lx-faint">{{ t('activity.metricUserMessage') }}</span>
        </div>

        <p v-if="store.errorMsg" class="mb-3 text-xs text-lx-danger-soft">{{ store.errorMsg }}</p>

        <div class="overflow-x-auto">
          <HeatmapGrid :layout="layout" :day-counts="dayCounts" :thresholds="thresholds" />
        </div>

        <div class="mt-3 flex items-center justify-between">
          <span class="text-lx-fs-sm text-lx-faint">{{ store.loading ? t('activity.loading') : '' }}</span>
          <HeatmapLegend />
        </div>
      </section>

      <HeatmapYearNav :years="years" :active="year" @select="selectYear" />
    </main>
  </div>
</template>
