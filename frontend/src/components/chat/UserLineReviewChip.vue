<script setup lang="ts">
/**
 * 用户消息里一条代码行评论的占位标签：`[docker-compose.yml:38-50]`。
 *
 * <p>hover 先给用户自己写的评论，代码行按需展开（评论是这条消息的意图，代码只是它的上下文）；
 * 点击走全站唯一的文件预览通道，定位到区间起始行。样式跟正文里的本地文件链接同族
 * （accent 色 + 文件图标），因为对用户来说它们是同一个手势。</p>
 *
 * <p>浮层开关走 {@link useLineReviewPopover} 的全局单例：相邻标签的浮层不允许同时存在，
 * 否则鼠标划过去时它们会叠成一摞。</p>
 */
import {computed, getCurrentInstance, inject, nextTick, onBeforeUnmount, ref, watch} from 'vue';
import {FILE_PREVIEW_KEY} from '../../types/filePreview';
import {useLineReviewPopover} from '../../composables/useLineReviewPopover';
import {useTheme} from '../../composables/useTheme';
import type {UserLineReviewItem} from '../../utils/userMessageParts';
import {t} from '../../i18n';

const props = defineProps<{item: UserLineReviewItem}>();

const {isDark} = useTheme();
const openFilePreview = inject(FILE_PREVIEW_KEY, null);
const popover = useLineReviewPopover();

/** 浮层单例的键：`item.id` 只在同一条消息内唯一，跨消息会撞，所以按组件实例发号（uid 全局唯一）。 */
const popoverId = `user-line-review-${getCurrentInstance()?.uid ?? 0}`;

const chipRef = ref<HTMLButtonElement>();
const popoverRef = ref<HTMLElement>();
const codeOpen = ref(false);
const placement = ref({top: 0, left: 0});
const active = computed(() => popover.isActive(popoverId));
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

const POPOVER_WIDTH = 360;
const VIEWPORT_GAP = 8;

/**
 * 计算浮层位置：水平夹在视口内；下方放不下且上方有空间时翻到标签上方。
 *
 * <p>浮层高度要等渲染完才量得到，所以打开时分两步：先按「贴在下方」定位避免首帧闪跳，
 * `nextTick` 后再按真实高度决定要不要翻上去。</p>
 */
const place = (): void => {
  const rect = chipRef.value?.getBoundingClientRect();
  if (!rect) return;
  const maxLeft = Math.max(VIEWPORT_GAP, window.innerWidth - POPOVER_WIDTH - VIEWPORT_GAP);
  const left = Math.min(Math.max(VIEWPORT_GAP, rect.left), maxLeft);
  const height = popoverRef.value?.offsetHeight ?? 0;
  const spaceBelow = window.innerHeight - rect.bottom - VIEWPORT_GAP;
  const fitsAbove = height > 0 && height > spaceBelow && rect.top - height - VIEWPORT_GAP > VIEWPORT_GAP;
  placement.value = {top: fitsAbove ? rect.top - height - VIEWPORT_GAP : rect.bottom + VIEWPORT_GAP, left};
};

/** 打开自己 = 抢占单例，别处的浮层当帧关闭。 */
const openPopover = (): void => {
  clearClose();
  place();
  popover.activate(popoverId);
  void nextTick(place);
};

/** 延迟关闭：鼠标从标签移到浮层要穿过空隙，留一点时间；但别处的浮层一旦被抢占，本浮层立即消失。 */
const scheduleClose = (): void => {
  clearClose();
  closeTimer = setTimeout(() => popover.deactivate(popoverId), 160);
};

/** 列表一滚锚点就失效：收起浮层，别让它飘在无关的行上。 */
const handleScroll = (): void => popover.deactivate(popoverId);

watch(active, open => {
  if (open) {
    window.addEventListener?.('scroll', handleScroll, true);
    return;
  }
  window.removeEventListener?.('scroll', handleScroll, true);
  clearClose();
  codeOpen.value = false;
});
onBeforeUnmount(() => {
  clearClose();
  popover.deactivate(popoverId);
  window.removeEventListener?.('scroll', handleScroll, true);
});

const toggleCode = (): void => {
  codeOpen.value = !codeOpen.value;
  void nextTick(place);
};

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
      :aria-expanded="active"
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
        v-if="active"
        ref="popoverRef"
        data-testid="user-line-review-popover"
        class="fixed z-[95] flex max-h-[70vh] w-[360px] flex-col gap-1.5 overflow-auto rounded-xl border p-2.5 text-xs leading-relaxed shadow-lg"
        :class="isDark
          ? 'border-lx-border-strong bg-lx-surface-elevated text-lx-primary-soft'
          : 'border-lx-border bg-lx-surface text-lx-primary-soft'"
        :style="{top: `${placement.top}px`, left: `${placement.left}px`}"
        @mouseenter="clearClose"
        @mouseleave="scheduleClose"
      >
        <p v-if="item.comment" class="whitespace-pre-wrap break-words select-text">{{ item.comment }}</p>
        <p v-else class="italic text-lx-faint">{{ t('chat.message.lineReviewEmptyComment') }}</p>
        <button
          type="button"
          class="cursor-pointer self-start text-lx-accent hover:text-lx-accent-hover"
          :aria-expanded="codeOpen"
          @click="toggleCode"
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
