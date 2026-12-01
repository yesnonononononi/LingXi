<script setup lang="ts">
/**
 * 批量模式的勾选框：二态（勾 / 空）+ 三态（部分选中显示横线）+ 禁用态。
 *
 * <p>抽出来的原因：同一个勾选框在侧栏有四个渲染点（亮色会话行、亮色工作区组头、暗色会话行、
 * 暗色组头），而暗色那两处必须用 `<span role="checkbox">` 而不是 `<button>` ——
 * 它们要嵌在 BranchedMenu 的行 `<button>` 里，嵌 button 是非法 HTML，浏览器会把标签拆散
 * 导致点击串到别的行。四个地方各写一份，迟早有一处忘了这条。</p>
 *
 * <p>尺寸固定 14px：与侧栏既有的会话气泡图标、折叠箭头同宽，替换掉它们时行内左边界不会跳动。</p>
 */
withDefaults(defineProps<{
  checked: boolean;
  /** 三态：部分选中。仅在组头勾选里用得到。 */
  indeterminate?: boolean;
  disabled?: boolean;
  title?: string;
}>(), {indeterminate: false, disabled: false, title: ''});

const emit = defineEmits<{(e: 'toggle'): void}>();

/** 禁用与「点了没反应」之间必须有一条分界线：禁用的不响应，可用的永远响应。 */
const onActivate = (disabled: boolean): void => {
  if (!disabled) emit('toggle');
};
</script>

<template>
  <span
    role="checkbox"
    :aria-checked="indeterminate ? 'mixed' : (checked ? 'true' : 'false')"
    :aria-disabled="disabled ? 'true' : undefined"
    :tabindex="disabled ? -1 : 0"
    :title="title || undefined"
    :class="[
      'flex h-3.5 w-3.5 shrink-0 items-center justify-center rounded border transition-colors',
      disabled
        ? 'border-lx-border-subtle text-lx-faint opacity-40 cursor-not-allowed'
        : checked || indeterminate
          ? 'border-lx-accent bg-lx-accent text-white cursor-pointer'
          : 'border-lx-border text-transparent hover:border-lx-accent cursor-pointer'
    ]"
    @click.stop="onActivate(disabled)"
    @keydown.space.prevent.stop="onActivate(disabled)"
  >
    <svg v-if="indeterminate" class="h-2.5 w-2.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="3.5" aria-hidden="true">
      <path stroke-linecap="round" d="M5 12h14" />
    </svg>
    <svg v-else-if="checked" class="h-2.5 w-2.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="3.5" aria-hidden="true">
      <path stroke-linecap="round" stroke-linejoin="round" d="M5 13l4 4L19 7" />
    </svg>
  </span>
</template>
