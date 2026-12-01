<script setup lang="ts">
/**
 * 工具行的增删行数标签（`+N −M`）。
 *
 * <p>唯一渲染点：主过程行与子会话抽屉都用它。展示口径（0 侧不单独出现、两侧都为 0 整块不显示）
 * 只在 `utils/toolRowUi#visibleDiffSides` 定义一次 —— 同一份数据两处长成两个样子，
 * 用户只会以为是两套统计。</p>
 */
import {computed} from 'vue';
import type {ToolRowDiffStat} from '../../../utils/toolRowUi';
import {visibleDiffSides} from '../../../utils/toolRowUi';

const props = defineProps<{
  stat: ToolRowDiffStat | null;
  /** 字号档位：主过程行用 `md`，子会话抽屉用 `sm`。 */
  size?: 'md' | 'sm';
}>();

const sides = computed(() => visibleDiffSides(props.stat));
</script>

<template>
  <span
    v-if="sides"
    class="inline-flex items-center gap-1 font-mono font-medium leading-none shrink-0 select-none ml-1"
    :class="size === 'sm' ? 'text-lx-fs-sm' : 'text-lx-fs-md'"
  >
    <span v-if="sides.plusLines !== undefined" class="text-lx-diff-add-ink">+{{ sides.plusLines }}</span>
    <span v-if="sides.minusLines !== undefined" class="text-lx-diff-del-ink">-{{ sides.minusLines }}</span>
  </span>
</template>
