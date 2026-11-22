<script setup lang="ts">
/**
 * 输入区行内意图标签（用于 Plan 模式、/agent、Skill 等）。
 *
 * <p>统一使用蓝色字体、无背景和边框，点击标签本身即可清除。</p>
 */
defineProps<{
  label: string;
  title?: string;
  testId?: string;
}>();

const emit = defineEmits<{
  (e: 'click'): void;
}>();
</script>

<template>
  <span
    :data-testid="testId"
    class="inline-flex items-center max-w-[240px] truncate text-xs font-medium leading-[22px] text-lx-accent dark:text-lx-accent select-none cursor-pointer hover:opacity-80 shrink-0 transition whitespace-nowrap"
    :title="title"
    @click.stop="emit('click')"
  >
    {{ label }}
  </span>
</template>
