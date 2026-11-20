<script setup lang="ts">
/**
 * 活动热力图面板：标题 + 概要 + 网格 + 图例。
 *
 * <p><b>为什么把这一坨抽成组件</b>：`/activity` 独立页面和设置里的「用户资料」tab 要展示
 * 同一张图。抽组件之前两边各写一遍「概要文案 + 网格 + 图例」，哪天要加一条统计说明，
 * 必然只加一处。这里只接收数据与回调，不自己取数，所以视觉基线场景可以直接喂固定数据，
 * 不必等网络。</p>
 *
 * <p><b>为什么没有年份导航与口径标签</b>：窗口固定今年、口径只有 Token 用量。
 * 一个只有唯一取值的下拉/按钮组不是控件，是噪音——它占的位置比它能改变的东西多。</p>
 *
 * <p>版式差异集中在 {@code compact}：设置弹窗里可用宽度只有 700 上下，
 * 独立页面则保持宽屏留白。</p>
 */

import {computed} from 'vue';
import {t, useI18n} from '../../i18n';
import {
  buildDayUsageIndex,
  buildHeatmapLayout,
  resolveHeatmapThresholds,
} from '../../utils/activityHeatmap';
import {formatCompactCount} from '../../utils/tokenUsageFormat';
import HeatmapGrid from './HeatmapGrid.vue';
import HeatmapLegend from './HeatmapLegend.vue';
import type {DailyTokenUsageVO} from '../../types/dailyTokenUsage';

const props = withDefaults(defineProps<{
  /** 数据；`null` 表示还没拿到（首次加载中或已失败）。 */
  series: DailyTokenUsageVO | null;
  loading?: boolean;
  errorMsg?: string;
  /** 紧凑版式：窄容器。 */
  compact?: boolean;
}>(), {
  loading: false,
  errorMsg: '',
  compact: false,
});

const {locale} = useI18n();

const year = computed(() => props.series?.year ?? new Date().getFullYear());
const layout = computed(() => buildHeatmapLayout(year.value));
const dayUsages = computed(() => buildDayUsageIndex(props.series?.days ?? []));
const thresholds = computed(() => resolveHeatmapThresholds(
  (props.series?.days ?? []).map((entry) => entry.tokens),
));
const totalTokens = computed(() => formatCompactCount(props.series?.totalTokens ?? 0, locale.value));
</script>

<template>
  <div
    :class="compact ? 'flex flex-col gap-2' : 'flex items-start gap-6'"
    data-role="activity-heatmap-panel"
  >
    <div :class="compact ? 'min-w-0' : 'min-w-0 flex-1'">
      <div class="mb-2 min-w-0">
        <p class="text-xs font-medium text-lx-primary" data-role="activity-summary">
          {{ (series?.totalTokens ?? 0) > 0
            ? t('activity.summary', {count: totalTokens})
            : t('activity.summaryEmpty') }}
        </p>
        <p class="mt-0.5 text-lx-fs-sm text-lx-faint">
          {{ t('activity.subtitle') }}
        </p>
      </div>

      <p v-if="errorMsg" class="mb-2 text-xs text-lx-danger-soft">{{ errorMsg }}</p>

      <div class="overflow-x-auto">
        <HeatmapGrid :layout="layout" :day-usages="dayUsages" :thresholds="thresholds" />
      </div>

      <div class="mt-2 flex items-center justify-between gap-2">
        <span class="text-lx-fs-sm text-lx-faint">{{ loading ? t('activity.loading') : '' }}</span>
        <HeatmapLegend />
      </div>
    </div>
  </div>
</template>
