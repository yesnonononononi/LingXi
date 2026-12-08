<script setup lang="ts">
/**
 * `read_document` 工具结果渲染器。
 *
 * <p>将分页页码、阅读模式、截断/扫描提示转为结构化摘要条，剥离末尾仅面向模型的
 * `[提示: ...]` 指令文本；正文继续保留等宽滚动预览。</p>
 */
import {computed} from 'vue';
import type {ToolResultRenderContext} from './toolResultRenderers';
import {parseDocumentToolResult} from '../../../../utils/documentResult';
import {t} from '../../../../i18n';

const props = defineProps<ToolResultRenderContext>();

const isFailed = computed(() => props.tool.status === 'failed');
const parsed = computed(() => (
  isFailed.value
    ? null
    : parseDocumentToolResult(props.payload.text, props.tool.args ?? props.tool.query)
));

const pageLabel = computed(() => {
  const view = parsed.value;
  if (!view || view.startPage == null || view.endPage == null || view.totalPages == null) return '';
  if (view.startPage === view.endPage) {
    return t('chat.message.documentPageSingle', {page: view.startPage, total: view.totalPages});
  }
  return t('chat.message.documentPages', {start: view.startPage, end: view.endPage, total: view.totalPages});
});

const modeLabel = computed(() => {
  const view = parsed.value;
  if (!view || view.totalPages == null) return '';
  return view.mode === 'images' ? t('chat.message.documentModeImages') : t('chat.message.documentModeText');
});
</script>

<template>
  <div v-if="isFailed" class="font-mono text-lx-fs-md leading-relaxed text-lx-danger whitespace-pre-wrap break-words select-text">
    {{ props.payload.text }}
  </div>
  <div v-else-if="parsed" class="space-y-1.5 select-text">
    <div v-if="parsed.title || pageLabel || parsed.truncated || parsed.sparse || parsed.nextStartPage != null"
      class="flex flex-wrap items-center gap-1.5 text-xs"
    >
      <span
        v-if="parsed.title"
        class="font-medium break-all"
        :class="props.isDark ? 'text-lx-secondary' : 'text-lx-primary-soft'"
      >{{ parsed.title }}</span>
      <span v-if="pageLabel" class="rounded px-1.5 py-0.5 bg-lx-surface-sunken text-lx-muted">{{ pageLabel }}</span>
      <span v-if="modeLabel" class="rounded px-1.5 py-0.5 bg-lx-surface-sunken text-lx-muted">{{ modeLabel }}</span>
      <span
        v-if="parsed.nextStartPage != null && parsed.totalPages != null"
        class="rounded px-1.5 py-0.5 bg-lx-surface-sunken text-lx-muted"
      >{{ t('chat.message.documentHasMore', {next: parsed.nextStartPage, total: parsed.totalPages}) }}</span>
      <span
        v-if="parsed.truncated || props.payload.truncated"
        class="rounded px-1.5 py-0.5 bg-lx-warning/15 text-lx-warning"
      >{{ t('chat.message.documentTruncated') }}</span>
      <span
        v-if="parsed.sparse"
        class="rounded px-1.5 py-0.5 bg-lx-warning/15 text-lx-warning"
      >{{ t('chat.message.documentSparseHint') }}</span>
    </div>

    <div
      v-if="parsed.mode === 'images' && parsed.startPage != null && parsed.endPage != null && parsed.totalPages != null"
      class="font-mono text-lx-fs-md text-lx-muted"
    >
      {{ t('chat.message.documentImagesRendered', {start: parsed.startPage, end: parsed.endPage, total: parsed.totalPages}) }}
    </div>

    <pre
      v-else-if="parsed.body"
      :class="[
        'font-mono text-lx-fs-md leading-relaxed whitespace-pre-wrap break-words overflow-x-auto max-h-[380px] scrollbar-thin select-text',
        props.isDark ? 'text-lx-secondary' : 'text-lx-primary-soft',
      ]"
    >{{ parsed.body }}</pre>
  </div>
</template>
