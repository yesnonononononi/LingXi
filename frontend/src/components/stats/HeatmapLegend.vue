<script setup lang="ts">
/**
 * 热力图的图例：少 → 多，五档色块与网格共用同一批令牌类。
 *
 * <p>图例必须和网格的档位一一对应。把颜色写死在两处是这类组件最常见的漂移来源，
 * 所以两边都只引用 `fill-lx-heat-*` / `bg-lx-heat-*`，色值只有 `tokens.css` 一份。</p>
 */

import {t} from '../../i18n';

/** 顺序即视觉强度：0（无活动）→ 4（最多）。 */
const LEVEL_CLASS: readonly string[] = [
  'bg-lx-heat-empty',
  'bg-lx-heat-low',
  'bg-lx-heat-mid',
  'bg-lx-heat-high',
  'bg-lx-heat-max',
];
</script>

<template>
  <div class="flex items-center gap-1.5 text-[11px] text-lx-text-faint" data-role="activity-heatmap-legend">
    <span>{{ t('activity.legendLess') }}</span>
    <span
      v-for="(cls, index) in LEVEL_CLASS"
      :key="index"
      :class="['inline-block h-2.5 w-2.5 rounded-sm', cls]"
      :data-level="index"
    />
    <span>{{ t('activity.legendMore') }}</span>
  </div>
</template>
