<script setup lang="ts">
import {computed} from 'vue';
import type {ChatInputContextUsageSlotProps} from '../../types/chatInputSlots';

/**
 * 全息指挥台 · 上下文遥测仪（输入框扩展包 `contextUsage` 槽位）：
 * 仅消费 ChatInputContextUsageSlotProps 只读投影与 --lx-* 语义变量，不接管外层容器的悬停事件。
 */
const props = defineProps<ChatInputContextUsageSlotProps>();

const parsedPercent = computed<number | null>(() => {
  if (!props.hasUsage || !props.contextUsageText) return null;
  const match = props.contextUsageText.match(/^(\d+(?:\.\d+)?)%/);
  if (!match) return null;
  const value = Number.parseFloat(match[1]);
  return Number.isFinite(value) ? Math.min(100, Math.max(0, value)) : null;
});

const displayPercent = computed(() => {
  if (parsedPercent.value === null) return '--%';
  return `${Math.round(parsedPercent.value)}%`;
});

const toneClass = computed(() => {
  if (parsedPercent.value === null) return 'lx-orbital-gauge--idle';
  if (parsedPercent.value >= 90) return 'lx-orbital-gauge--danger';
  if (parsedPercent.value >= 70) return 'lx-orbital-gauge--warn';
  return 'lx-orbital-gauge--ok';
});

const meterWidth = computed(() => {
  if (parsedPercent.value === null) return '0%';
  return `${parsedPercent.value}%`;
});
</script>

<template>
  <div class="relative inline-flex items-center">
    <div
      :class="[
        'lx-orbital-gauge inline-flex items-center gap-1.5 h-7 px-2 rounded-lg border font-mono text-[11px] font-semibold tracking-tight tabular-nums select-none transition-colors duration-200',
        toneClass
      ]"
    >
      <svg
        data-slot="context-usage"
        class="w-4 h-4 -rotate-90 shrink-0"
        viewBox="0 0 16 16"
        aria-hidden="true"
      >
        <circle
          cx="8"
          cy="8"
          r="6"
          fill="none"
          stroke="currentColor"
          stroke-opacity="0.18"
          stroke-width="2"
          stroke-dasharray="2 1.8"
        />
        <circle
          cx="8"
          cy="8"
          r="6"
          fill="none"
          stroke="currentColor"
          stroke-width="2.2"
          stroke-linecap="round"
          class="lx-orbital-gauge-arc"
          :stroke-dasharray="props.contextRingDash"
        />
        <circle
          cx="8"
          cy="8"
          r="2"
          fill="currentColor"
          :class="props.hasUsage ? 'lx-orbital-gauge-core' : 'opacity-30'"
        />
      </svg>
      <span>{{ displayPercent }}</span>
    </div>

    <div
      v-if="props.tooltipVisible"
      role="tooltip"
      class="lx-orbital-tooltip pointer-events-none absolute bottom-full left-1/2 -translate-x-1/2 mb-2.5 min-w-[200px] px-3 py-2 rounded-xl border border-lx-border-strong bg-lx-surface-elevated text-lx-fs-xs text-lx-primary shadow-xl z-50 backdrop-blur-md"
    >
      <div class="flex items-center justify-between gap-3 mb-1.5 font-mono text-[10px] uppercase tracking-wider text-lx-muted">
        <span>CONTEXT TELEMETRY</span>
        <span :class="toneClass">{{ displayPercent }}</span>
      </div>
      <div class="h-1.5 w-full rounded-full bg-lx-surface-sunken overflow-hidden mb-1.5">
        <div
          class="h-full rounded-full transition-[width] duration-300"
          :class="parsedPercent !== null && parsedPercent >= 90 ? 'bg-lx-danger' : parsedPercent !== null && parsedPercent >= 70 ? 'bg-lx-warning' : 'bg-lx-accent'"
          :style="{ width: meterWidth }"
        />
      </div>
      <div class="text-lx-secondary whitespace-nowrap">{{ props.contextUsageTip }}</div>
    </div>
  </div>
</template>

<style scoped>
.lx-orbital-gauge--idle {
  border-color: var(--lx-border-faint);
  background: color-mix(in srgb, var(--lx-surface-sunken) 70%, transparent);
  color: var(--lx-text-faint);
}

.lx-orbital-gauge--ok {
  border-color: color-mix(in srgb, var(--lx-accent) 40%, var(--lx-border-default));
  background: color-mix(in srgb, var(--lx-accent) 10%, var(--lx-surface-sunken));
  color: var(--lx-accent);
}

.lx-orbital-gauge--warn {
  border-color: color-mix(in srgb, var(--lx-warning) 50%, var(--lx-border-default));
  background: color-mix(in srgb, var(--lx-warning) 12%, var(--lx-surface-sunken));
  color: var(--lx-warning);
}

.lx-orbital-gauge--danger {
  border-color: color-mix(in srgb, var(--lx-danger) 55%, var(--lx-border-default));
  background: color-mix(in srgb, var(--lx-danger) 14%, var(--lx-surface-sunken));
  color: var(--lx-danger);
}

.lx-orbital-gauge-arc {
  transition: stroke-dasharray 400ms cubic-bezier(0.23, 1, 0.32, 1);
}

@media (prefers-reduced-motion: no-preference) {
  .lx-orbital-gauge-core {
    animation: lx-orbital-pulse 2.4s ease-in-out infinite;
  }

  .lx-orbital-tooltip {
    animation: lx-orbital-tip-in 180ms cubic-bezier(0.23, 1, 0.32, 1) both;
  }
}

@keyframes lx-orbital-pulse {
  0%, 100% {
    opacity: 0.45;
  }
  50% {
    opacity: 1;
  }
}

@keyframes lx-orbital-tip-in {
  from {
    opacity: 0;
    transform: translateY(4px) scale(0.97);
  }
  to {
    opacity: 1;
    transform: translateY(0) scale(1);
  }
}
</style>
