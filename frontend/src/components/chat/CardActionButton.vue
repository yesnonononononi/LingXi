<script setup lang="ts">
import {computed} from 'vue';

/**
 * 卡片主 / 次操作按钮的统一实现。
 *
 * <p>为什么统一：此前三类卡片的主操作是三套实现（WebGL 流光 / 实心绿 / 实心蓝），
 * 尺寸、圆角、focus-visible、disabled 各不相同，同一时间线上的主操作看起来不像同一控件家族。
 * 这里收成同一 size / 圆角 / focus-visible / disabled 规范，语义色由 `tone` 决定
 * （批准/执行=emerald，作答提交=blue，拒绝=danger，中性=neutral）。</p>
 */
const props = withDefaults(defineProps<{
  /** 语义色 */
  tone?: 'emerald' | 'blue' | 'danger' | 'neutral';
  /** 实心（主操作）/ 描边（次操作） */
  variant?: 'solid' | 'outline';
  disabled?: boolean;
  loading?: boolean;
  isDark?: boolean;
  /**
   * 实心按钮的强调级别：`surface` 用当前表面色（默认，与卡面同色靠阴影浮起）；
   * `accent` 用反色实心（light 黑底白字 / dark 白底黑字），给「卡面本身就是纯白/纯黑」的卡片用 ——
   * 否则同色实心按钮落在同色卡面上等于隐身。
   */
  emphasis?: 'surface' | 'accent';
  /** 原生 button type */
  nativeType?: 'button' | 'submit';
}>(), {
  tone: 'emerald',
  variant: 'solid',
  disabled: false,
  loading: false,
  isDark: false,
  emphasis: 'surface',
  nativeType: 'button'
});

const classes = computed(() => {
  const base = 'inline-flex items-center justify-center gap-1.5 rounded-xl text-xs font-medium px-4 py-1.5 transition cursor-pointer select-none'
    + ' focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-offset-1'
    + ' disabled:opacity-50 disabled:cursor-not-allowed';
  const ring = 'focus-visible:ring-lx-border/50';

  if (props.variant === 'outline') {
    const outline = {
      emerald: props.isDark
        ? 'border border-lx-border-subtle text-lx-secondary hover:bg-lx-surface-hover hover:border-lx-border-subtle'
        : 'border border-lx-border text-lx-secondary hover:bg-lx-canvas-subtle hover:border-lx-border-strong',
      blue: props.isDark
        ? 'border border-lx-border-subtle text-lx-secondary hover:bg-lx-surface-hover hover:border-lx-border-subtle'
        : 'border border-lx-border text-lx-secondary hover:bg-lx-canvas-subtle hover:border-lx-border-strong',
      danger: props.isDark
        ? 'border border-lx-border-subtle text-lx-tertiary hover:border-lx-danger/60 hover:bg-lx-danger/30 hover:text-lx-danger-hover'
        : 'border border-lx-border text-lx-tertiary hover:border-lx-danger-soft hover:bg-lx-danger-soft/70 hover:text-lx-danger-hover',
      neutral: props.isDark
        ? 'border border-lx-border-subtle text-lx-tertiary hover:bg-lx-surface-hover hover:border-lx-border-subtle'
        : 'border border-lx-border text-lx-secondary hover:bg-lx-canvas-subtle hover:border-lx-border-strong'
    }[props.tone];
    return [base, outline, ring];
  }

  const monochromeSolid = props.emphasis === 'accent'
    ? 'bg-lx-accent hover:bg-lx-accent-hover text-lx-on-accent shadow-xs'
    : props.isDark
      ? 'bg-lx-surface hover:bg-lx-surface-active text-lx-primary shadow-xs'
      : 'bg-lx-surface hover:bg-lx-surface-elevated text-lx-primary shadow-xs';
  const solid = {
    emerald: monochromeSolid,
    blue: monochromeSolid,
    danger: 'bg-lx-danger hover:bg-lx-danger-hover text-lx-on-accent shadow-xs',
    neutral: monochromeSolid
  }[props.tone];
  return [base, solid, ring];
});
</script>

<template>
  <button :type="nativeType" :disabled="disabled || loading" :class="classes">
    <svg v-if="loading" class="w-3.5 h-3.5 animate-spin" fill="none" viewBox="0 0 24 24" aria-hidden="true">
      <circle class="opacity-25" cx="12" cy="12" r="10" stroke="currentColor" stroke-width="4"></circle>
      <path class="opacity-75" fill="currentColor" d="M4 12a8 8 0 018-8v8H4z"></path>
    </svg>
    <slot v-else name="icon" />
    <span><slot /></span>
  </button>
</template>
