<script setup lang="ts">
/**
 * 兜底结果渲染器：纯文本 `pre`。
 *
 * <p>class 与改造前 `ToolCallRenderer` 的 `v-else-if="tool.result"` 分支逐字一致 ——
 * 这条分支覆盖 33 个工具里的大多数，任何像素变化都是全局回归。</p>
 */
import type {ToolResultRenderContext} from './toolResultRenderers';

const props = defineProps<ToolResultRenderContext>();
</script>

<template>
  <pre
    :class="['font-mono text-lx-fs-md leading-relaxed whitespace-pre-wrap overflow-x-auto max-h-[380px] scrollbar-thin select-text', props.isDark ? 'text-lx-secondary' : 'text-lx-primary-soft']"
  >{{ props.payload.text }}</pre>
</template>
