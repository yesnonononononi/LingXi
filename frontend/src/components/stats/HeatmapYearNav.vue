<script setup lang="ts">
/**
 * 年份切换。
 *
 * <p>只做"给定年份列表 + 当前选中"，不自己算年份范围：范围由数据可用性决定（本地库可能只有
 * 近两年），列表来源放在页面上，切年份的手段放这里，两边职责不混。</p>
 */

import {t} from '../../i18n';

const props = defineProps<{
  years: readonly number[];
  active: number;
  /**
   * 排列方向。
   *
   * <p>`vertical` 是独立页面的右栏；`horizontal` 给设置弹窗里的紧凑版式——
   * 那里可用宽度只有 700 上下，竖排导航会白吃 60px，网格本来就快顶到右边界了。</p>
   */
  orientation?: 'vertical' | 'horizontal';
}>();

const emit = defineEmits<{(e: 'select', year: number): void}>();

const select = (year: number): void => {
  if (year === props.active) {
    return;
  }
  emit('select', year);
};
</script>

<template>
  <nav
    :class="[
      'flex gap-1 text-xs',
      props.orientation === 'horizontal' ? 'flex-row flex-wrap items-center' : 'flex-col items-stretch',
    ]"
    :aria-label="t('activity.yearNavLabel')"
    data-role="activity-year-nav"
  >
    <button
      v-for="year in years"
      :key="year"
      type="button"
      :data-year="year"
      :aria-current="year === active ? 'true' : undefined"
      :class="[
        'rounded-md px-2 py-1 transition-colors',
        props.orientation === 'horizontal' ? 'text-center' : 'text-left px-3',
        year === active
          ? 'bg-lx-accent text-lx-on-accent'
          : 'text-lx-tertiary hover:bg-lx-surface-hover hover:text-lx-primary',
      ]"
      @click="select(year)"
    >{{ year }}</button>
  </nav>
</template>
