<script setup lang="ts">
/**
 * 用户消息里一条代码行评论的占位标签：`[docker-compose.yml:38-50]`。
 *
 * <p>hover 先给用户自己写的评论，代码行按需展开（评论是这条消息的意图，代码只是它的上下文）；
 * 点击走全站唯一的文件预览通道，定位到区间起始行。样式跟正文里的本地文件链接同族
 * （accent 色 + 文件图标），因为对用户来说它们是同一个手势。</p>
 */
import {computed, inject, onBeforeUnmount, ref, watch} from 'vue';
import {FILE_PREVIEW_KEY} from '../../types/filePreview';
import {useTheme} from '../../composables/useTheme';
import type {UserLineReviewItem} from '../../utils/userMessageParts';
import {t} from '../../i18n';

const props = defineProps<{item: UserLineReviewItem}>();

const {isDark} = useTheme();
const openFilePreview = inject(FILE_PREVIEW_KEY, null);

const chipRef = ref<HTMLButtonElement>();
const hoverOpen = ref(false);
const codeOpen = ref(false);
const anchor = ref({top: 0, left: 0});
let closeTimer: ReturnType<typeof setTimeout> | undefined;

const label = computed(() => {
  const span = props.item.end > props.item.start ? `${props.item.start}-${props.item.end}` : `${props.item.start}`;
  return `[${props.item.fileName}:${span}]`;
});
const openTitle = computed(() => t('chat.message.lineReviewOpenFile', {line: props.item.start}));
const codeText = computed(() =>
  props.item.code.map((line, offset) => `${props.item.start + offset} | ${line}`).join('\n')
);

const clearClose = (): void => {
  if (!closeTimer) return;
  clearTimeout(closeTimer);
  closeTimer = undefined;
};

/** 打开浮层：水平夹在视口内，垂直贴在标签下方（消息列表在视口内滚动，fixed 不会跑偏）。 */
const openPopover = (): void => {
  clearClose();
  const rect = chipRef.value?.getBoundingClientRect();
  if (!rect) return;
  const width = 360;
  anchor.value = {
    top: rect.bottom + 8,
    left: Math.min(Math.max(8, rect.left), Math.max(8, window.innerWidth - width - 8))
  };
  hoverOpen.value = true;
};

/** 延迟关闭：鼠标从标签移到浮层要留出穿过空隙的时间。 */
const scheduleClose = (): void => {
  clearClose();
  closeTimer = setTimeout(() => {
    hoverOpen.value = false;
    codeOpen.value = false;
  }, 160);
};

// 列表一滚，锚点坐标就失效了：直接收起，别让浮层飘在无关的行上。
// 事件 API 用可选调用：组件会在测试 harness 的非浏览器 window 桩上渲染。
const handleScroll = (): void => {
  hoverOpen.value = false;
  codeOpen.value = false;
};
watch(hoverOpen, open => {
  if (open) window.addEventListener?.('scroll', handleScroll, true);
  else window.removeEventListener?.('scroll', handleScroll, true);
});
onBeforeUnmount(() => {
  clearClose();
  window.removeEventListener?.('scroll', handleScroll, true);
});

const openFile = (): void => {
  openFilePreview?.({path: props.item.filePath, line: props.item.start});
};
</script>

<template>
  <span class="relative inline-flex min-w-0 whitespace-normal">
    <button
      ref="chipRef"
      type="button"
      data-testid="user-line-review-chip"
      class="inline-flex cursor-pointer items-center gap-1 rounded px-1 text-lx-accent transition-colors hover:bg-lx-accent-soft"
      :aria-label="openTitle"
      @mouseenter="openPopover"
      @mouseleave="scheduleClose"
      @focus="openPopover"
      @blur="scheduleClose"
      @click="openFile"
    >
      <svg
        class="h-3.5 w-3.5 shrink-0"
        viewBox="0 0 24 24"
        fill="none"
        stroke="currentColor"
        stroke-width="1.8"
        aria-hidden="true"
        focusable="false"
      >
        <path stroke-linecap="round" stroke-linejoin="round" d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8zM14 2v6h6" />
      </svg>
      <span class="font-medium">{{ label }}</span>
    </button>

    <Teleport to="body">
      <div
        v-if="hoverOpen"
        data-testid="user-line-review-popover"
        class="fixed z-[95] flex w-[360px] flex-col gap-1.5 rounded-xl border p-2.5 text-xs leading-relaxed shadow-lg"
        :class="isDark
          ? 'border-lx-border-strong bg-lx-surface-elevated text-lx-primary-soft'
          : 'border-lx-border bg-lx-surface text-lx-primary-soft'"
        :style="{top: `${anchor.top}px`, left: `${anchor.left}px`}"
        @mouseenter="clearClose"
        @mouseleave="scheduleClose"
      >
        <p v-if="item.comment" class="whitespace-pre-wrap break-words select-text">{{ item.comment }}</p>
        <p v-else class="italic text-lx-faint">{{ t('chat.message.lineReviewEmptyComment') }}</p>
        <button
          type="button"
          class="cursor-pointer self-start text-lx-accent hover:text-lx-accent-hover"
          :aria-expanded="codeOpen"
          @click="codeOpen = !codeOpen"
        >
          {{ t('chat.message.lineReviewCodeLines', {count: item.code.length}) }}
        </button>
        <pre
          v-if="codeOpen"
          class="max-h-40 overflow-auto rounded-lg p-2 font-mono text-[11px] whitespace-pre-wrap break-all"
          :class="isDark ? 'bg-lx-canvas/70 text-lx-secondary' : 'bg-lx-canvas-subtle text-lx-primary-soft'"
        >{{ codeText }}</pre>
      </div>
    </Teleport>
  </span>
</template>
