<script setup lang="ts">
/**
 * 活动热力图面板：标题 + 概要 + 网格 + 图例 + 年份切换。
 *
 * <p><b>为什么把这一坨抽成组件</b>：`/activity` 独立页面和设置里的「用户资料」tab 要展示
 * 同一张图。抽组件之前两边各写一遍「概要文案 + 时区提示 + 网格 + 图例 + 年份导航」，
 * 哪天要加一条统计说明，必然只加一处。这里只接收数据与回调，不自己取数，
 * 所以视觉基线场景可以直接喂固定数据，不必等网络。</p>
 *
 * <p>版式差异集中在 {@code compact}：设置弹窗里可用宽度只有 700 上下，年份导航从竖排改成
 * 横排，网格允许横向滚动；独立页面则保持「网格在左、年份在右」的宽屏版式。</p>
 */

import {computed} from 'vue';
import {t} from '../../i18n';
import {
  buildDayCountIndex,
  buildHeatmapLayout,
  formatTzOffsetLabel,
  resolveHeatmapThresholds,
} from '../../utils/activityHeatmap';
import HeatmapGrid from './HeatmapGrid.vue';
import HeatmapLegend from './HeatmapLegend.vue';
import HeatmapYearNav from './HeatmapYearNav.vue';
import type {DailyActivityVO} from '../../types/activityStats';

const props = withDefaults(defineProps<{
  /** 数据；`null` 表示还没拿到（首次加载中或已失败）。 */
  activity: DailyActivityVO | null;
  year: number;
  years: readonly number[];
  loading?: boolean;
  errorMsg?: string;
  /** 紧凑版式：年份横排、窄容器、默认给一个「打开完整页面」入口。 */
  compact?: boolean;
  /** 是否显示「打开完整页面」入口；省略时跟随 compact。 */
  showOpenFull?: boolean;
}>(), {
  loading: false,
  errorMsg: '',
  compact: false,
  showOpenFull: undefined,
});

const emit = defineEmits<{
  (e: 'select-year', year: number): void;
  (e: 'open-full'): void;
}>();

const layout = computed(() => buildHeatmapLayout(props.year));
const dayCounts = computed(() => buildDayCountIndex(props.activity?.days ?? []));
const thresholds = computed(() => resolveHeatmapThresholds(
  (props.activity?.days ?? []).map((entry) => entry.count),
));
const total = computed(() => props.activity?.total ?? 0);
const tzHint = computed(() => formatTzOffsetLabel(props.activity?.tzOffsetMinutes ?? 0));
const openFullVisible = computed(() => props.showOpenFull ?? props.compact);
</script>

<template>
  <div
    :class="compact ? 'flex flex-col gap-2' : 'flex items-start gap-6'"
    data-role="activity-heatmap-panel"
  >
    <div :class="compact ? 'min-w-0' : 'min-w-0 flex-1'">
      <!-- compact 把年份横排放进标题行：竖排导航要白吃 60px 宽度，这里没有那么多宽度可浪费 -->
      <div class="mb-2 flex flex-wrap items-center justify-between gap-2">
        <div class="min-w-0">
          <p class="text-xs font-medium text-lx-primary" data-role="activity-summary">
            {{ total > 0 ? t('activity.summary', {count: total}) : t('activity.summaryEmpty') }}
          </p>
          <p class="mt-0.5 text-lx-fs-sm text-lx-faint">
            {{ t('activity.subtitle', {zone: tzHint}) }}
          </p>
        </div>
        <HeatmapYearNav
          v-if="compact"
          :years="years"
          :active="year"
          orientation="horizontal"
          @select="emit('select-year', $event)"
        />
        <!-- 宽版把口径标在右上：页面顶部没有别的东西，放了也不挤；紧凑版由所在 tab 自己标 -->
        <span v-else class="shrink-0 text-lx-fs-sm text-lx-faint">{{ t('activity.metricUserMessage') }}</span>
      </div>

      <p v-if="errorMsg" class="mb-2 text-xs text-lx-danger-soft">{{ errorMsg }}</p>

      <div class="overflow-x-auto">
        <HeatmapGrid :layout="layout" :day-counts="dayCounts" :thresholds="thresholds" />
      </div>

      <div class="mt-2 flex items-center justify-between gap-2">
        <span class="text-lx-fs-sm text-lx-faint">{{ loading ? t('activity.loading') : '' }}</span>
        <div class="flex items-center gap-3">
          <HeatmapLegend />
          <button
            v-if="openFullVisible"
            type="button"
            class="rounded-md border border-lx-border px-2 py-1 text-lx-fs-sm text-lx-tertiary transition-colors hover:bg-lx-surface-hover hover:text-lx-primary"
            data-role="activity-open-full"
            @click="emit('open-full')"
          >{{ t('activity.openFull') }}</button>
        </div>
      </div>
    </div>

    <HeatmapYearNav
      v-if="!compact"
      :years="years"
      :active="year"
      @select="emit('select-year', $event)"
    />
  </div>
</template>
