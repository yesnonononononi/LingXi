<script setup lang="ts">
/**
 * 左上角浮动提示卡的共享外壳：图标 + 内容区 + 右上角关闭。
 *
 * 抽出的理由：上下文事实卡与定时任务通知卡此前各自维护一份逐行同构的 scoped CSS
 * （容器尺寸、图标圆底、内容区留白、关闭按钮热区、220ms 上浮入场全都一样），
 * 改一处忘另一处就是两张卡视觉分叉。外壳只认「怎么摆」，内容由插槽决定。
 *
 * 额外的 `data-*` 属性（如 `data-testid`、`data-phase`）由使用方直接传，落到根元素。
 */
defineProps<{
  /** 关闭按钮的无障碍文案 */
  closeLabel: string;
}>();

const emit = defineEmits<{
  (e: 'dismiss'): void;
}>();
</script>

<template>
  <div class="lx-notice-card" role="status">
    <span class="lx-notice-card__icon" aria-hidden="true">
      <slot name="icon" />
    </span>

    <div class="lx-notice-card__content">
      <slot />
    </div>

    <button
      type="button"
      class="lx-notice-card__close"
      data-testid="notice-card-close"
      :aria-label="closeLabel"
      :title="closeLabel"
      @click.stop="emit('dismiss')"
    >
      <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" aria-hidden="true">
        <line x1="6.5" y1="6.5" x2="17.5" y2="17.5" />
        <line x1="17.5" y1="6.5" x2="6.5" y2="17.5" />
      </svg>
    </button>
  </div>
</template>

<style scoped>
/* 颜色与形态一律走主题令牌：深浅两套值由 tokens.css 的 .dark 提供，
   这里不再写第二份深色覆盖 —— 抄一遍颜色就意味着换主题时它会掉队。 */
.lx-notice-card {
  position: relative;
  display: flex;
  align-items: flex-start;
  flex-shrink: 0;
  gap: 10px;
  width: 286px;
  max-width: 100%;
  box-sizing: border-box;
  padding: 12px 12px 12px 13px;
  border-radius: var(--lx-radius-lg);
  border: 1px solid var(--lx-border-subtle);
  background: var(--lx-surface-elevated);
  box-shadow: var(--lx-shadow-2);
  animation: lx-notice-in 220ms cubic-bezier(0.22, 1, 0.36, 1);
}

.lx-notice-card__icon {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 24px;
  height: 24px;
  flex: 0 0 24px;
  border-radius: var(--lx-radius-full);
  background: var(--lx-accent);
  color: var(--lx-text-on-accent);
}

.lx-notice-card__icon :deep(svg) {
  width: 14px;
  height: 14px;
}

.lx-notice-card__content {
  min-width: 0;
  flex: 1 1 auto;
  display: flex;
  flex-direction: column;
  gap: 3px;
  padding-right: 14px;
}

.lx-notice-card__close {
  position: absolute;
  top: 8px;
  right: 8px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 18px;
  height: 18px;
  border: 0;
  border-radius: var(--lx-radius-sm);
  background: transparent;
  color: var(--lx-text-faint);
  cursor: pointer;
  transition: background-color 140ms ease, color 140ms ease;
}

.lx-notice-card__close svg {
  width: 11px;
  height: 11px;
}

.lx-notice-card__close:hover {
  background: var(--lx-surface-hover);
  color: var(--lx-text-primary);
}

@keyframes lx-notice-in {
  from {
    opacity: 0;
    transform: translateY(8px);
  }
  to {
    opacity: 1;
    transform: translateY(0);
  }
}
</style>
