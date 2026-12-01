<script setup lang="ts">
/**
 * 文件编辑结果渲染器：行级 diff。
 *
 * <p>文本取自工具入参（`oldText` / `newText`），行号取自后端随事件下发的区间，
 * 因此流式过程中零请求，也不会把全文塞进事件流。</p>
 *
 * <p>没有可渲染的编辑文本时退回文本兜底 —— 失败态、以及历史消息只带行数不带正文的情况
 * 都走这里，绝不伪造空 diff。</p>
 */
import {computed} from 'vue';
import type {ToolResultRenderContext} from './toolResultRenderers';
import {isFileMutationTool} from '../../../../utils/toolMeta';
import {buildEditDiffLines} from '../../../../utils/toolRowUi';
import TextResult from './TextResult.vue';

const props = defineProps<ToolResultRenderContext>();

const diffLines = computed(() => (isFileMutationTool(props.tool.toolName)
  ? buildEditDiffLines({
    query: props.tool.query,
    oldStartLine: props.tool.oldStartLine,
    newStartLine: props.tool.newStartLine,
  })
  : null));
</script>

<template>
  <!-- 文件写入行级 diff：单滚动框，行号列垂直对齐。
       文字统一走中性前景色，增删只靠淡色底纹区分 —— 整行染红绿会让代码难读，
       也让色弱用户分不出增删。 -->
  <div
    v-if="diffLines"
    class="rounded-xl border border-lx-border-subtle bg-lx-surface-sunken overflow-hidden"
  >
    <div
      class="max-h-[19rem] overflow-y-auto py-1.5 font-lx-code text-lx-fs-md leading-5 select-text scrollbar-thin"
      :class="props.isDark ? 'text-lx-secondary' : 'text-lx-primary-soft'"
    >
      <div
        v-for="(line, index) in diffLines"
        :key="index"
        class="flex items-start"
        :class="line.kind === 'add' ? 'bg-lx-diff-add-bg' : 'bg-lx-diff-del-bg'"
      >
        <span class="w-12 shrink-0 select-none pr-2 text-right opacity-45">{{ line.lineNumber ?? '' }}</span>
        <span class="w-4 shrink-0 select-none opacity-55">{{ line.kind === 'add' ? '+' : '-' }}</span>
        <span class="min-w-0 flex-1 whitespace-pre-wrap break-all pr-3">{{ line.text }}</span>
      </div>
    </div>
  </div>
  <TextResult v-else v-bind="props" />
</template>
