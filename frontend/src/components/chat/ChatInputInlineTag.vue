<script setup lang="ts">
/**
 * 输入区行内意图标签（用于 Plan 模式、/agent、Skill、协作团队等）。
 *
 * <p>统一使用蓝色字体、无背景和边框，点击标签本身即可清除。</p>
 *
 * <p>{@code disabled}：标签仍要显示（它投影的是「本轮处在什么状态」），但此刻清除会被后端
 * 拒绝（如团队切换锁定），点下去只是白跑一次往返。禁用只抑制点击，不隐藏事实。</p>
 */
defineProps<{
  label: string;
  title?: string;
  testId?: string;
  disabled?: boolean;
}>();

const emit = defineEmits<{
  (e: 'click'): void;
}>();

const handleClick = (disabled?: boolean): void => {
  if (disabled) return;
  emit('click');
};
</script>

<template>
  <span
    :data-testid="testId"
    :aria-disabled="disabled ? 'true' : undefined"
    class="inline-flex items-center max-w-[240px] truncate text-xs font-medium leading-[22px] text-lx-accent dark:text-lx-accent select-none cursor-pointer hover:opacity-80 shrink-0 transition whitespace-nowrap"
    :class="{ 'cursor-not-allowed opacity-60 hover:opacity-60': disabled }"
    :title="title"
    @click.stop="handleClick(disabled)"
  >
    {{ label }}
  </span>
</template>
