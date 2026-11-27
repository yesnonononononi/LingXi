<script setup lang="ts">
/**
 * 累计用量统计条：累计 Token、峰值、最长任务用时、最长/当前连续天数。
 *
 * <p><b>为什么只接收数据不自己取数</b>：与 {@link ActivityHeatmapPanel} 同一个理由 ——
 * 视觉基线场景要能喂固定数据渲染，不能被网络卡住。取数在所在的 tab 里做一次。</p>
 *
 * <p><b>为什么数值在这里就格式化好</b>：格式化表由 {@link formatCompactCount} 等函数统一提供，
 * 组件里只做「取哪个数、配哪条标签」的映射；把 if 散进模板会让「亿/万」的阈值口径
 * 变成每个调用点各自的约定。</p>
 *
 * <p><b>从未结算过</b>（`summary` 为 null）：显示全 0 而不是空白。空白会被理解成
 * 「功能坏了」，而 0 是真实语义 —— 确实还没用过。</p>
 */

import {computed} from 'vue';
import SlotOutlet from '../../extensions/slots/SlotOutlet.vue';
import {t, useI18n} from '../../i18n';
import {formatCompactCount, formatDays, formatDuration} from '../../utils/tokenUsageFormat';
import type {TokenUsageSummaryVO} from '../../types/tokenUsage';

const props = withDefaults(defineProps<{
  /** 读数；`null` 表示还没拿到（首次加载中或已失败）。 */
  summary: TokenUsageSummaryVO | null;
  /** 区块标题；空串表示由调用方自己排版标题（只渲染数值条）。 */
  title?: string;
  loading?: boolean;
  /** 取数失败文案；非空时在条下方提示，数值仍按 0 展示。 */
  errorMsg?: string;
}>(), {
  title: '',
  loading: false,
  errorMsg: '',
});

interface MetricCell {
  /** i18n key。 */
  labelKey: string;
  /** 已格式化好的数值。 */
  value: string;
  /** 稳定的 DOM 标记，供用例与视觉基线锚定。 */
  role: string;
}

/** 语言必须取自全局响应式状态：`t()` 与格式化看的是同一个 locale，不能一个显式一个隐式。 */
const {locale} = useI18n();

/**
 * 五格读数。顺序与产品定位一致：总量 → 峰值 → 单次时长 → 连续天数，
 * 从「一共多少」收敛到「最近是否还连着」。
 */
const cells = computed<MetricCell[]>(() => {
  const data = props.summary;
  const active = locale.value;
  return [
    {
      labelKey: 'settings.profile.totalTokens',
      value: formatCompactCount(data?.totalTokens ?? 0, active),
      role: 'total-tokens',
    },
    {
      labelKey: 'settings.profile.peakTokens',
      value: formatCompactCount(data?.peakDailyTokens ?? 0, active),
      role: 'peak-tokens',
    },
    {
      labelKey: 'settings.profile.longestTask',
      value: formatDuration(data?.longestTaskMillis ?? 0, active),
      role: 'longest-task',
    },
    {
      labelKey: 'settings.profile.longestStreak',
      value: formatDays(data?.longestStreakDays ?? 0, active),
      role: 'longest-streak',
    },
    {
      labelKey: 'settings.profile.currentStreak',
      value: formatDays(data?.currentStreakDays ?? 0, active),
      role: 'current-streak',
    },
  ];
});
</script>

<template>
  <SlotOutlet name="stats.token.usageBar" kind="single" :owner="{ loading: !!loading, title }">
  <div data-role="token-usage-bar">
    <h5 v-if="title" class="mb-2 text-xs font-semibold text-lx-primary">{{ title }}</h5>
    <div
      class="flex items-stretch rounded-xl border border-lx-border-subtle bg-lx-surface py-3"
      :class="loading && summary ? 'opacity-60' : ''"
      :aria-busy="loading || undefined"
    >
      <div
        v-for="(cell, index) in cells"
        :key="cell.role"
        class="flex min-w-0 flex-1 flex-col items-center gap-1 px-2 text-center"
        :class="index === 0 ? '' : 'border-l border-lx-border-subtle'"
        :data-role="cell.role"
      >
        <span
          v-if="loading && !summary"
          class="lx-skeleton inline-block h-5 w-12 rounded-md"
          aria-hidden="true"
        />
        <span v-else class="text-sm font-semibold text-lx-primary">{{ cell.value }}</span>
        <span class="text-lx-fs-sm text-lx-faint">{{ t(cell.labelKey) }}</span>
      </div>
    </div>
    <p v-if="errorMsg" class="mt-1 text-xs text-lx-danger-soft">{{ errorMsg }}</p>
  </div>
  </SlotOutlet>
</template>
