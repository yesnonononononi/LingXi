<script setup lang="ts">
/**
 * 四类互动卡片统一的 header：类型标签(12px semibold) + 标题（可截断）+ 右侧操作插槽。
 *
 * <p>此前四种表达与三种标题尺度并存，同一时间线上看不出是同一控件家族。
 * 统一后：类型标签固定 12px semibold，标题为二级信息；状态由正文区的已决横幅/选项区表达，
 * 不用彩色圆点。</p>
 */
withDefaults(defineProps<{
  /** 类型标签，如「计划」「提问」「命令审批」「子代理委派」 */
  typeLabel: string;
  /** 标题（可空）；过长截断并挂 title 提示 */
  title?: string;
  isDark?: boolean;
}>(), {
  title: '',
  isDark: false
});
</script>

<template>
  <div class="flex items-center justify-between gap-2 select-none">
    <div class="flex items-center gap-2 min-w-0">
      <span :class="['text-xs font-semibold flex-shrink-0', 'text-lx-tertiary']">
        {{ typeLabel }}
      </span>
      <span
        v-if="title"
        :title="title"
        :class="['text-sm font-medium truncate', 'text-lx-primary-soft']"
      >
        {{ title }}
      </span>
    </div>
    <div class="flex items-center gap-1 flex-shrink-0">
      <slot name="actions" />
    </div>
  </div>
</template>
