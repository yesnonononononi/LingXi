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
    class="flex flex-col items-stretch gap-1 text-xs"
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
        'rounded-md px-3 py-1 text-left transition-colors',
        year === active
          ? 'bg-lx-accent text-lx-text-on-accent'
          : 'text-lx-text-tertiary hover:bg-lx-surface-hover hover:text-lx-text-primary',
      ]"
      @click="select(year)"
    >{{ year }}</button>
  </nav>
</template>
