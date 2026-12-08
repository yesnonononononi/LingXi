<script setup lang="ts">
/**
 * 文件编辑结果渲染器：行级 diff。
 *
 * <p>文本取自工具入参（`oldText` / `newText`，整文件写入取 `content`），行号取自后端随事件
 * 下发的区间，比较与行号推进全在 `utils/fileMutationDiff` 里做一次 —— 因此流式过程中零请求，
 * 也不会把全文塞进事件流；正文的增删与卡片头部后端的 `+N/−M` 同口径，不再自相矛盾。</p>
 *
 * <p>没有可渲染的编辑文本时退回文本兜底 —— 失败态、以及历史消息只带行数不带正文的情况
 * 都走这里，绝不伪造空 diff。改动过大时只给说明，逐行内容去文件预览看。</p>
 */
import {computed} from 'vue';
import type {ToolResultRenderContext} from './toolResultRenderers';
import {isFileMutationTool} from '../../../../utils/toolMeta';
import {buildMutationDiff} from '../../../../utils/fileMutationDiff';
import {t} from '../../../../i18n';
import TextResult from './TextResult.vue';

const props = defineProps<ToolResultRenderContext>();

const diff = computed(() => (isFileMutationTool(props.tool.toolName)
  ? buildMutationDiff({
    toolName: props.tool.toolName,
    query: props.tool.query,
    oldStartLine: props.tool.oldStartLine,
    newStartLine: props.tool.newStartLine,
    editRanges: props.tool.editRanges,
  })
  : null));

const note = computed(() => {
  switch (diff.value?.note) {
    case 'oversize':
      return t('chat.message.diffOversize');
    case 'full-rewrite':
      return t('chat.message.diffFullRewrite');
    default:
      return '';
  }
});

/** 行底色：增删各一档，分隔行用浅边界与弱化前景色区分，未变动行不铺底色。 */
const rowClass = (kind: 'context' | 'add' | 'del' | 'separator'): string => {
  if (kind === 'add') return 'bg-lx-diff-add-bg';
  if (kind === 'del') return 'bg-lx-diff-del-bg';
  if (kind === 'separator') return 'border-y border-lx-border-faint text-lx-muted opacity-70';
  return '';
};

const marker = (kind: 'context' | 'add' | 'del' | 'separator'): string => (kind === 'add' ? '+' : kind === 'del' ? '-' : '');
</script>

<template>
  <!-- 文件写入行级 diff：单滚动框，行号列垂直对齐。
       文字统一走中性前景色，增删只靠淡色底纹区分 —— 整行染红绿会让代码难读，
       也让色弱用户分不出增删。 -->
  <div
    v-if="diff"
    class="rounded-xl border border-lx-border-subtle bg-lx-surface-sunken overflow-hidden"
  >
    <p
      v-if="note"
      class="px-3 py-2 text-lx-fs-md text-lx-muted border-b border-lx-border-faint"
    >{{ note }}</p>
    <div
      v-if="diff.lines.length"
      class="max-h-[19rem] overflow-auto py-1.5 font-lx-code text-lx-fs-md leading-5 select-text scrollbar-thin"
      :class="props.isDark ? 'text-lx-secondary' : 'text-lx-primary-soft'"
    >
      <div class="min-w-full w-max">
        <div
          v-for="(line, index) in diff.lines"
          :key="index"
          class="flex items-start"
          :class="rowClass(line.kind)"
        >
          <span class="w-12 shrink-0 select-none pr-2 text-right opacity-45">{{ line.lineNumber ?? '' }}</span>
          <span class="w-4 shrink-0 select-none opacity-55">{{ marker(line.kind) }}</span>
          <span class="flex-1 whitespace-pre pr-3">{{ line.text }}</span>
        </div>
      </div>
    </div>
  </div>
  <TextResult v-else v-bind="props" />
</template>
