<script setup lang="ts">
/**
 * 输入区 `@` 文件搜索浮层：按相对路径/文件名筛选工作区文件与图片。
 */
import {nextTick, ref, watch} from 'vue';
import {Doc01Icon, Image01Icon} from '@hugeicons/core-free-icons';
import {HugeiconsIcon, type IconArray} from '@hugeicons/vue';
import type {WorkspaceDirEntry} from '../../types/filePreview';
import {isSupportedMentionImage} from '../../utils/fileMention';
import {MUTED} from '../../utils/promptBarStyles';
import {t} from '../../i18n';

const props = defineProps<{
  results: WorkspaceDirEntry[];
  activeIndex: number;
  loading: boolean;
  error: string;
  query: string;
  truncated: boolean;
  partial: boolean;
  isDark: boolean;
}>();

const emit = defineEmits<{
  (e: 'select', entry: WorkspaceDirEntry): void;
  (e: 'hover', index: number): void;
}>();

const rowRefs = ref<(HTMLButtonElement | null)[]>([]);

const dirLabel = (relativePath: string): string => {
  const slash = relativePath.lastIndexOf('/');
  return slash > 0 ? relativePath.slice(0, slash) : '';
};

watch(
  () => [props.activeIndex, props.results.length] as const,
  async ([idx]) => {
    await nextTick();
    const row = rowRefs.value[idx];
    if (row && typeof row.scrollIntoView === 'function') {
      row.scrollIntoView({ block: 'nearest' });
    }
  }
);
</script>

<template>
  <div
    data-testid="chat-file-mention-menu"
    data-slot="chat-input-file-mention-menu"
    role="listbox"
    :aria-label="t('chat.input.fileMentionTitle')"
    class="bottom-[calc(100%+8px)] z-50 absolute inset-x-0 lx-material-popover p-1.5 rounded-xl border [animation:prompt-bar-pop_180ms_cubic-bezier(0.23,1,0.32,1)_both]"
    :class="isDark ? 'border-lx-border-subtle text-lx-secondary' : 'border-lx-border text-lx-primary-soft'"
  >
    <div class="flex items-center justify-between gap-2 px-2.5 pt-1 pb-1.5 text-xs font-medium select-none border-b border-lx-border-subtle">
      <span :class="MUTED">
        {{ t('chat.input.fileMentionTitle') }}
        <span v-if="query" class="ml-1 text-lx-primary">@{{ query }}</span>
      </span>
      <span v-if="partial" class="text-[11px] font-normal" :class="MUTED">
        {{ t('chat.input.fileMentionPartialHint') }}
      </span>
      <span v-else-if="truncated" class="text-[11px] font-normal" :class="MUTED">
        {{ t('chat.input.fileMentionTruncatedHint') }}
      </span>
    </div>

    <div class="relative max-h-60 overflow-y-auto scrollbar-thin space-y-0.5 pt-1">
      <div
        v-if="error"
        role="alert"
        class="px-3 py-3 text-xs text-center text-lx-danger"
      >
        {{ error }}
      </div>
      <div
        v-else-if="loading && results.length === 0"
        class="px-3 py-3 text-xs text-center"
        :class="MUTED"
      >
        {{ t('chat.input.fileMentionSearching') }}
      </div>
      <div
        v-else-if="!query.trim()"
        class="px-3 py-3 text-xs text-center"
        :class="MUTED"
      >
        {{ t('chat.input.fileMentionPrompt') }}
      </div>
      <div
        v-else-if="results.length === 0"
        class="px-3 py-3 text-xs text-center"
        :class="MUTED"
      >
        {{ t('chat.input.fileMentionEmpty') }}
      </div>

      <button
        v-for="(entry, idx) in results"
        :key="entry.path"
        :ref="el => { rowRefs[idx] = el as HTMLButtonElement | null; }"
        type="button"
        role="option"
        :aria-selected="idx === activeIndex"
        class="relative flex items-center justify-between gap-3 px-3 py-2 rounded-lg text-xs cursor-pointer select-none w-full text-left border-0 outline-none transition-colors"
        :class="idx === activeIndex ? 'bg-lx-primary/8 text-lx-primary' : 'bg-transparent hover:bg-lx-primary/5'"
        @mousedown.prevent
        @mouseenter="emit('hover', idx)"
        @click="emit('select', entry)"
      >
        <span class="flex items-center gap-2 min-w-0 shrink-0 max-w-[55%]">
          <HugeiconsIcon
            :icon="(isSupportedMentionImage(entry.path) ? Image01Icon : Doc01Icon) as IconArray"
            :size="14"
            :stroke-width="2"
            class="shrink-0"
            :class="isSupportedMentionImage(entry.path) ? 'text-lx-accent' : MUTED"
            aria-hidden="true"
          />
          <span class="font-medium truncate text-lx-primary">
            {{ entry.name }}
          </span>
        </span>
        <span
          v-if="dirLabel(entry.path)"
          class="text-xs truncate text-right flex-1 min-w-0"
          :class="MUTED"
          :title="entry.path"
        >
          {{ dirLabel(entry.path) }}
        </span>
      </button>
    </div>
  </div>
</template>
