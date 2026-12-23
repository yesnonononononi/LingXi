<script setup lang="ts">
import {computed} from 'vue';
import {t, useI18n} from '../../i18n';
import {formatCompactCount} from '../../utils/tokenUsageFormat';
import type {
  HeatmapPalette,
  TokenUsageBreakdownItemVO,
  TokenUsageBreakdownVO,
  TokenUsageGroupBy,
  TokenUsageRange,
} from '../../types/tokenUsage';

const props = withDefaults(defineProps<{
  breakdown: TokenUsageBreakdownVO | null;
  groupBy: TokenUsageGroupBy;
  range: TokenUsageRange;
  palette?: HeatmapPalette;
  loading?: boolean;
  errorMsg?: string;
}>(), {
  palette: 'BLUE',
  loading: false,
  errorMsg: '',
});

const emit = defineEmits<{
  (e: 'update:groupBy', value: TokenUsageGroupBy): void;
  (e: 'update:range', value: TokenUsageRange): void;
}>();

const {locale} = useI18n();

const groupOptions = computed(() => [
  {value: 'MODEL' as const, label: t('settings.profile.breakdownByModel')},
  {value: 'WORKSPACE' as const, label: t('settings.profile.breakdownByWorkspace')},
]);

const rangeOptions = computed(() => [
  {value: '7D' as const, label: t('settings.profile.range7D')},
  {value: '30D' as const, label: t('settings.profile.range30D')},
  {value: 'ALL' as const, label: t('settings.profile.rangeAll')},
]);

const items = computed(() => props.breakdown?.items ?? []);

const maxItemTokens = computed(() => {
  let max = 0;
  for (const item of items.value) {
    if (item.totalTokens > max) max = item.totalTokens;
  }
  return max;
});

const barColorClass = computed(() => {
  if (props.palette === 'GREEN') return 'bg-emerald-500';
  if (props.palette === 'GRAY') return 'bg-lx-primary';
  return 'bg-blue-500';
});

function resolveLabel(item: TokenUsageBreakdownItemVO): string {
  if (item.label && item.label.trim()) return item.label;
  if (item.key === 'UNKNOWN') return t('settings.profile.breakdownUnknownModel');
  if (item.key === 'UNBOUND') return t('settings.profile.breakdownUnboundWorkspace');
  if (item.key === 'OTHER') return t('settings.profile.breakdownOther');
  return item.key;
}

function resolveBarPercent(item: TokenUsageBreakdownItemVO): string {
  const max = maxItemTokens.value;
  if (max <= 0 || item.totalTokens <= 0) return '0%';
  const pct = Math.max(2, Math.round((item.totalTokens / max) * 100));
  return `${pct}%`;
}

function formatCacheHitRate(rate: number): string {
  const clamped = Math.max(0, Math.min(1, Number.isFinite(rate) ? rate : 0));
  return `${Math.round(clamped * 100)}%`;
}

function formatShareRatio(ratio: number): string {
  const clamped = Math.max(0, Math.min(1, Number.isFinite(ratio) ? ratio : 0));
  const pct = clamped * 100;
  return pct > 0 && pct < 1 ? '<1%' : `${Math.round(pct)}%`;
}
</script>

<template>
  <section
    class="rounded-xl border border-lx-border-subtle bg-lx-surface p-4"
    data-role="token-usage-breakdown"
  >
    <div class="mb-3 flex flex-wrap items-center justify-between gap-2">
      <h5 class="text-xs font-semibold text-lx-primary">{{ t('settings.profile.breakdownTitle') }}</h5>
      <div class="flex flex-wrap items-center gap-2">
        <div
          class="flex items-center gap-0.5 rounded-lg border border-lx-border-subtle p-0.5"
          role="group"
          :aria-label="t('settings.profile.breakdownTitle')"
          data-role="breakdown-group-toggle"
        >
          <button
            v-for="opt in groupOptions"
            :key="opt.value"
            type="button"
            class="cursor-pointer rounded-md px-2 py-0.5 text-lx-fs-sm transition-colors"
            :class="groupBy === opt.value
              ? 'bg-lx-surface-hover font-medium text-lx-primary'
              : 'text-lx-faint hover:text-lx-primary'"
            :aria-pressed="groupBy === opt.value"
            @click="emit('update:groupBy', opt.value)"
          >{{ opt.label }}</button>
        </div>

        <div
          class="flex items-center gap-0.5 rounded-lg border border-lx-border-subtle p-0.5"
          role="group"
          data-role="breakdown-range-toggle"
        >
          <button
            v-for="opt in rangeOptions"
            :key="opt.value"
            type="button"
            class="cursor-pointer rounded-md px-2 py-0.5 text-lx-fs-sm transition-colors"
            :class="range === opt.value
              ? 'bg-lx-surface-hover font-medium text-lx-primary'
              : 'text-lx-faint hover:text-lx-primary'"
            :aria-pressed="range === opt.value"
            @click="emit('update:range', opt.value)"
          >{{ opt.label }}</button>
        </div>
      </div>
    </div>

    <p v-if="errorMsg" class="mb-2 text-xs text-lx-danger-soft">{{ errorMsg }}</p>

    <div v-if="loading && !breakdown" class="space-y-2.5 py-1" role="status" aria-busy="true">
      <div v-for="n in 4" :key="n" class="lx-skeleton h-5 w-full rounded-md" aria-hidden="true" />
    </div>

    <p v-else-if="items.length === 0" class="py-4 text-center text-xs text-lx-faint">
      {{ t('settings.profile.breakdownEmpty') }}
    </p>

    <div
      v-else
      class="space-y-2.5"
      :class="loading ? 'opacity-60 transition-opacity' : ''"
    >
      <div
        v-for="item in items"
        :key="item.key"
        class="grid grid-cols-[minmax(120px,180px)_1fr_auto] items-center gap-3"
        data-role="breakdown-row"
      >
        <div class="min-w-0">
          <div class="truncate text-xs font-medium text-lx-primary" :title="resolveLabel(item)">
            {{ resolveLabel(item) }}
          </div>
          <div
            v-if="item.secondaryLabel"
            class="truncate text-lx-fs-xs text-lx-faint"
            :title="item.secondaryLabel"
          >
            {{ item.secondaryLabel }}
          </div>
        </div>

        <div class="h-1.5 w-full overflow-hidden rounded-full bg-lx-surface-sunken">
          <div
            class="h-full rounded-full transition-all duration-300"
            :class="barColorClass"
            :style="{ width: resolveBarPercent(item) }"
          />
        </div>

        <div class="flex shrink-0 items-baseline justify-end gap-2 text-right tabular-nums">
          <span class="text-xs font-medium text-lx-primary">
            {{ formatCompactCount(item.totalTokens, locale) }}
          </span>
          <span class="text-lx-fs-xs text-lx-faint">
            {{
              groupBy === 'MODEL'
                ? t('settings.profile.breakdownCacheHit', { rate: formatCacheHitRate(item.cacheHitRate) })
                : t('settings.profile.breakdownShare', { share: formatShareRatio(item.shareRatio) })
            }}
          </span>
        </div>
      </div>
    </div>
  </section>
</template>
