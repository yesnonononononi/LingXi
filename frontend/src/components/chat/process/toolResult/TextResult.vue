<script setup lang="ts">
/**
 * 兜底结果渲染器：纯文本 `pre`。
 *
 * <p>保留原始换行，超宽行横向滚动而不自动折行（覆盖未单独定制渲染器的工具输出）。</p>
 */
import type {ToolResultRenderContext} from './toolResultRenderers';

const props = defineProps<ToolResultRenderContext>();
</script>

<template>
  <pre
    :class="['font-mono text-lx-fs-md leading-relaxed whitespace-pre overflow-x-auto max-h-[380px] scrollbar-thin select-text', props.isDark ? 'text-lx-secondary' : 'text-lx-primary-soft']"
  >{{ props.payload.text }}</pre>
</template>
