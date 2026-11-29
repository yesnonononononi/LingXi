<script setup lang="ts">
/**
 * 代码行评论集卡片：一次送审里的全部评论摊平展示。
 *
 * <p>纯展示 + 两个意图（关卡片、打开文件预览），自己不管开合、定位与传送门——
 * 那些是 {@link UserLineReviewSet} 的活。卡片独立成组件的收益是能单独挂载验证内容，
 * 不必连带浮层几何一起造。</p>
 *
 * <p>文件名只在文件切换时出现一次：一次送审锚定同一个文件，逐条重复文件名纯属噪音；
 * 消息里若混了不同文件（多条请求拼在一起），每换一个文件重新标一次。</p>
 */
import {computed} from 'vue';
import {useTheme} from '../../composables/useTheme';
import type {UserLineReviewItem} from '../../utils/userMessageParts';
import {t} from '../../i18n';

const props = defineProps<{items: UserLineReviewItem[]}>();

const emit = defineEmits<{
  (event: 'close'): void;
  (event: 'openFile', item: UserLineReviewItem): void;
}>();

const {isDark} = useTheme();

const showFileName = (index: number): boolean =>
  index === 0 || props.items[index - 1]?.filePath !== props.items[index]?.filePath;

const codeText = (item: UserLineReviewItem): string => item.code.join('\n');

const openFileTitle = (item: UserLineReviewItem): string =>
  t('chat.message.lineReviewOpenFile', {line: item.start});

const closeTitle = computed(() => t('chat.message.lineReviewSetClose'));
</script>

<template>
  <div
    data-testid="user-line-review-card"
    class="flex max-h-[70vh] w-[420px] max-w-[calc(100vw-16px)] flex-col gap-2 overflow-auto rounded-xl border p-3 text-xs leading-relaxed shadow-lg"
    :class="isDark
      ? 'border-lx-border-strong bg-lx-surface-elevated text-lx-primary-soft'
      : 'border-lx-border bg-lx-surface text-lx-primary-soft'"
  >
    <div class="flex items-center justify-between">
      <span class="text-sm font-medium">{{ t('chat.message.lineReviewSetTitle') }}</span>
      <button
        type="button"
        data-testid="user-line-review-card-close"
        class="cursor-pointer rounded p-0.5 text-lx-faint hover:text-lx-primary-soft"
        :aria-label="closeTitle"
        @click="emit('close')"
      >
        <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true" focusable="false">
          <path stroke-linecap="round" d="M6 6l12 12M18 6L6 18" />
        </svg>
      </button>
    </div>

    <template v-for="(item, index) in items" :key="item.id">
      <button
        v-if="showFileName(index)"
        type="button"
        data-testid="user-line-review-file"
        class="mt-1 inline-flex cursor-pointer items-center gap-1 self-start font-medium text-lx-accent hover:underline"
        :title="openFileTitle(item)"
        @click="emit('openFile', item)"
      >
        <svg class="h-3.5 w-3.5 shrink-0" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true" focusable="false">
          <path stroke-linecap="round" stroke-linejoin="round" d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8zM14 2v6h6" />
        </svg>
        <span>{{ item.fileName }}</span>
      </button>

      <pre
        v-if="item.code.length"
        data-testid="user-line-review-code"
        class="max-h-40 cursor-pointer overflow-auto rounded-lg p-2 font-mono text-[11px] whitespace-pre-wrap break-all"
        :class="isDark ? 'bg-lx-canvas/70 text-lx-secondary' : 'bg-lx-canvas-subtle text-lx-primary-soft'"
        :title="openFileTitle(item)"
        @click="emit('openFile', item)"
      >{{ codeText(item) }}</pre>

      <p
        v-if="item.comment"
        data-testid="user-line-review-comment"
        class="whitespace-pre-wrap break-words select-text"
      >{{ item.comment }}</p>
    </template>
  </div>
</template>
