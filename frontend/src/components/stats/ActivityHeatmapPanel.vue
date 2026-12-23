<script setup lang="ts">
/**
 * 活动热力图面板：一行总数 + 聚合粒度切换 + 网格 + 图例。
 *
 * <p><b>为什么把这一坨抽成组件</b>：`/activity` 独立页面和设置里的「用户资料」tab 要展示
 * 同一张图。抽组件之前两边各写一遍「概要文案 + 网格 + 图例」，哪天要加一条统计说明，
 * 必然只加一处。这里只接收数据与回调，不自己取数，所以视觉基线场景可以直接喂固定数据，
 * 不必等网络。</p>
 *
 * <p><b>为什么只剩一行总数</b>：副标题解释的是「这张图是什么」，而图就在下面——
 * 标题旁边写着「Token 用量」、格子上写着日期、图例写着少/多，再补一句「今年每天的 Token
 * 用量，按本机时区切天」只是把用户已经看见的东西读一遍。加载态也不再单独占一行，
 * 它和总数说明的是同一件事：数字还没到。这一行还能整体关掉（{@code showSummary}）：
 * 设置卡片上方已有「累计用量」，同一屏报两次总量只会让用户挑一个信。</p>
 *
 * <p><b>为什么聚合粒度是纯前端切换</b>：三档读的是同一份每日数据。多开一个接口参数，
 * 就会多出「图上是每周、数字是每天」这种自相矛盾的时机；一年最多 366 条，
 * 本地算一遍是微秒级，没有理由让网络参与。</p>
 *
 * <p>版式差异集中在 {@code compact}：设置弹窗里可用宽度只有 700 上下，
 * 独立页面则保持宽屏留白。</p>
 */

import {computed, ref} from 'vue';
import SlotOutlet from '../../extensions/slots/SlotOutlet.vue';
import {t, useI18n} from '../../i18n';
import type {HeatmapGranularity, HeatmapWeekStart} from '../../utils/activityHeatmap';
import {
  buildDayUsageIndex,
  buildHeatmapLayout,
  resolveHeatmapThresholds,
  resolveHeatmapValues,
} from '../../utils/activityHeatmap';
import {formatCompactCount} from '../../utils/tokenUsageFormat';
import HeatmapGrid from './HeatmapGrid.vue';
import HeatmapLegend from './HeatmapLegend.vue';
import type {DailyTokenUsageVO} from '../../types/dailyTokenUsage';
import type {HeatmapPalette} from '../../types/tokenUsage';

const props = withDefaults(defineProps<{
  /** 数据；`null` 表示还没拿到（首次加载中或已失败）。 */
  series: DailyTokenUsageVO | null;
  loading?: boolean;
  errorMsg?: string;
  /** 紧凑版式：窄容器。 */
  compact?: boolean;
  /**
   * 是否在网格上方显示「今年共 X Token」那行。
   *
   * <p>设置里的卡片上方已经有一条「累计用量」，同一块区域报两次总量，用户就得挑一个信——
   * 所以那里传 false，只留卡片标题。独立页面没有别的总量，保持默认 true。</p>
   */
  showSummary?: boolean;
  /** 热力图周起始日（默认周日以兼容独立页面，设置页按用户偏好传入）。 */
  weekStartsOn?: HeatmapWeekStart;
  /** 热力图色阶（BLUE 使用默认主题令牌，GREEN / GRAY 覆盖局部 CSS 变量）。 */
  palette?: HeatmapPalette;
}>(), {
  loading: false,
  errorMsg: '',
  compact: false,
  showSummary: true,
  weekStartsOn: 'SUNDAY',
  palette: 'BLUE',
});

const {locale} = useI18n();

const year = computed(() => props.series?.year ?? new Date().getFullYear());
const layout = computed(() => buildHeatmapLayout(year.value, props.weekStartsOn));
const dayUsages = computed(() => buildDayUsageIndex(props.series?.days ?? []));

/**
 * 当前聚合粒度。默认「每天」：它是唯一能一眼看清单日峰值的档位，
 * 另外两档是读了之后才会想看的视角。
 */
const granularity = ref<HeatmapGranularity>('day');

const granularityOptions = computed(() => [
  {value: 'day' as const, label: t('activity.granularityDay')},
  {value: 'week' as const, label: t('activity.granularityWeek')},
  {value: 'cumulative' as const, label: t('activity.granularityCumulative')},
]);

/** 格子取值：三档各自的一份映射，网格与分档都只认它。 */
const values = computed(() => resolveHeatmapValues(granularity.value, layout.value, dayUsages.value));

/**
 * 分档阈值跟着当前取值走。
 *
 * <p>每周/累计的量级比单日大一个数量级，沿用单日的阈值会让整张图清一色最深档。
 * 累计值是单调递增曲线，分位数落在曲线上会把全年摊成四段深浅——正是它想表达的
 * 「总量在第几周开始陡起来」。</p>
 */
const thresholds = computed(() => resolveHeatmapThresholds([...values.value.values()]));

const totalTokens = computed(() => formatCompactCount(props.series?.totalTokens ?? 0, locale.value));

/** 一行说完总数；数字没到就说「还没到」，不另设加载行。 */
const summaryText = computed(() => {
  if (props.loading && !props.series) {
    return t('activity.loading');
  }
  return (props.series?.totalTokens ?? 0) > 0
    ? t('activity.summary', {count: totalTokens.value})
    : t('activity.summaryEmpty');
});
</script>

<template>
  <SlotOutlet name="stats.activity.heatmap" kind="single" :owner="{ compact: !!compact, showSummary: !!showSummary }">
  <div
    :class="compact ? 'flex flex-col gap-2' : 'flex items-start gap-6'"
    :data-palette="palette"
    data-role="activity-heatmap-panel"
  >
    <div :class="compact ? 'min-w-0' : 'min-w-0 flex-1'">
      <div class="mb-2 flex items-center justify-between gap-3">
        <p
          v-if="showSummary"
          class="min-w-0 truncate text-xs font-medium text-lx-primary"
          data-role="activity-summary"
        >
          <template v-if="loading && !series">
            <span class="lx-skeleton inline-block h-3.5 w-36 align-middle" aria-hidden="true" />
            <span class="sr-only">{{ summaryText }}</span>
          </template>
          <template v-else>{{ summaryText }}</template>
        </p>
        <div
          class="ml-auto flex shrink-0 items-center gap-0.5 rounded-lg border border-lx-border-subtle p-0.5"
          role="group"
          :aria-label="t('activity.granularityLabel')"
          data-role="activity-granularity"
        >
          <button
            v-for="option in granularityOptions"
            :key="option.value"
            type="button"
            class="rounded-md px-2 py-0.5 text-lx-fs-sm transition-colors"
            :class="granularity === option.value
              ? 'bg-lx-surface-hover font-medium text-lx-primary'
              : 'text-lx-faint hover:text-lx-primary'"
            :aria-pressed="granularity === option.value"
            :data-role="`activity-granularity-${option.value}`"
            @click="granularity = option.value"
          >{{ option.label }}</button>
        </div>
      </div>

      <p v-if="errorMsg" class="mb-2 text-xs text-lx-danger-soft">{{ errorMsg }}</p>

      <div v-if="loading && !series" role="status" aria-busy="true" class="space-y-2 py-1">
        <span class="sr-only">{{ t('activity.loading') }}</span>
        <div class="lx-skeleton h-[108px] w-full rounded-xl" aria-hidden="true" />
      </div>
      <div v-else class="overflow-x-auto">
        <HeatmapGrid
          :layout="layout"
          :values="values"
          :thresholds="thresholds"
          :granularity="granularity"
          :week-starts-on="weekStartsOn"
        />
      </div>

      <div class="mt-2 flex items-center justify-end">
        <HeatmapLegend />
      </div>
    </div>
  </div>
  </SlotOutlet>
</template>

<style scoped>
[data-palette="GREEN"] {
  --lx-heat-low: #0e4429;
  --lx-heat-mid: #006d32;
  --lx-heat-high: #26a641;
  --lx-heat-max: #39d353;
}

:global(html.light) [data-palette="GREEN"],
:global(html[data-theme="light"]) [data-palette="GREEN"] {
  --lx-heat-low: #bbf7d0;
  --lx-heat-mid: #4ade80;
  --lx-heat-high: #16a34a;
  --lx-heat-max: #15803d;
}

[data-palette="GRAY"] {
  --lx-heat-low: #27272a;
  --lx-heat-mid: #52525b;
  --lx-heat-high: #a1a1aa;
  --lx-heat-max: #f4f4f5;
}

:global(html.light) [data-palette="GRAY"],
:global(html[data-theme="light"]) [data-palette="GRAY"] {
  --lx-heat-low: #d4d4d8;
  --lx-heat-mid: #a1a1aa;
  --lx-heat-high: #52525b;
  --lx-heat-max: #18181b;
}
</style>
