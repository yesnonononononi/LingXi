<script setup lang="ts">
/**
 * 用户消息里的代码行评论集入口：一条消息里的多条行评论**合并成一个药丸按钮**
 * （「评论于：N 条评论」），点开是卡片 {@link UserLineReviewCard}。
 *
 * <p>一次送审天然就是一个集合（同一文件、同一次请求），拆成一条评论一个标签只会让同一条
 * 消息堆满重复的文件名与行号。</p>
 *
 * <p>浮层开关走 {@link useLineReviewPopover} 的全局单例：同一条消息里的多个集合、以及相邻消息
 * 之间的浮层不允许同时存在。点卡片里的**文件名**走全站唯一的文件预览通道定位到该条评论的起始行；
 * 代码块只负责看，点了不跳转（它要能滚，误触就跳走太吵）。</p>
 */
import {computed, getCurrentInstance, inject, nextTick, onBeforeUnmount, ref, watch} from 'vue';
import {FILE_PREVIEW_KEY} from '../../types/filePreview';
import {useLineReviewPopover} from '../../composables/useLineReviewPopover';
import {useTheme} from '../../composables/useTheme';
import type {UserLineReviewItem} from '../../utils/userMessageParts';
import UserLineReviewCard from './UserLineReviewCard.vue';
import {t} from '../../i18n';

const props = defineProps<{items: UserLineReviewItem[]}>();

const {isDark} = useTheme();
const openFilePreview = inject(FILE_PREVIEW_KEY, null);
const popover = useLineReviewPopover();

/** 浮层单例的键：集合在一条消息内不唯一，跨消息更会撞，所以按组件实例发号（uid 全局唯一）。 */
const popoverId = `user-line-review-set-${getCurrentInstance()?.uid ?? 0}`;

const chipRef = ref<HTMLButtonElement>();
const shellRef = ref<HTMLElement>();
const placement = ref({top: 0, left: 0});
const active = computed(() => popover.isActive(popoverId));
const count = computed(() => props.items.length);

const CARD_WIDTH = 420;
const VIEWPORT_GAP = 8;

/**
 * 计算浮层位置：水平夹在视口内；下方放不下且上方有空间时翻到按钮上方。
 *
 * <p>浮层高度要等渲染完才量得到，所以打开时分两步：先按「贴在下方」定位避免首帧闪跳，
 * `nextTick` 后再按真实高度决定要不要翻上去。</p>
 */
const place = (): void => {
  // 锚点还没挂进文档时量不到几何，这一帧就不定位（`nextTick` 之后还会再量一次）。
  const rect = chipRef.value?.getBoundingClientRect?.();
  if (!rect) return;
  const maxLeft = Math.max(VIEWPORT_GAP, window.innerWidth - CARD_WIDTH - VIEWPORT_GAP);
  const left = Math.min(Math.max(VIEWPORT_GAP, rect.right - CARD_WIDTH), maxLeft);
  const height = shellRef.value?.offsetHeight ?? 0;
  const spaceBelow = window.innerHeight - rect.bottom - VIEWPORT_GAP;
  const fitsAbove = height > 0 && height > spaceBelow && rect.top - height - VIEWPORT_GAP > VIEWPORT_GAP;
  placement.value = {top: fitsAbove ? rect.top - height - VIEWPORT_GAP : rect.bottom + VIEWPORT_GAP, left};
};

const open = (): void => {
  place();
  popover.activate(popoverId);
  void nextTick(place);
};
const close = (): void => popover.deactivate(popoverId);
const toggle = (): void => {
  if (active.value) close();
  else open();
};

const openFile = (item: UserLineReviewItem): void => {
  openFilePreview?.({
    path: item.filePath,
    line: item.start,
    endLine: item.end >= item.start ? item.end : undefined,
    source: 'lineReview',
  });
};

/** 点浮层外部收起；按 Esc 同样收起（卡片里有可滚动长代码，键鼠两条出口都要有）。 */
const handlePointerDown = (event: Event): void => {
  const target = event.target as Node | null;
  if (!target) return;
  if (shellRef.value?.contains(target) || chipRef.value?.contains(target)) return;
  close();
};
const handleKeydown = (event: KeyboardEvent): void => {
  if (event.key === 'Escape') close();
};
/** 列表一滚锚点就失效：收起浮层，别让它飘在无关的行上。 */
const handleScroll = (event: Event): void => {
  const target = event.target as Node | null;
  // 卡片自己的代码块要能滚（scroll 不冒泡，但捕获阶段会从 window 一路派发下来）：
  // 滚动源在浮层内部时不算锚点失效，否则鼠标一滚卡片就自己消失了。
  if (target && shellRef.value?.contains(target)) return;
  close();
};

watch(active, isActive => {
  if (isActive) {
    window.addEventListener?.('pointerdown', handlePointerDown, true);
    window.addEventListener?.('keydown', handleKeydown);
    window.addEventListener?.('scroll', handleScroll, true);
    return;
  }
  window.removeEventListener?.('pointerdown', handlePointerDown, true);
  window.removeEventListener?.('keydown', handleKeydown);
  window.removeEventListener?.('scroll', handleScroll, true);
});
onBeforeUnmount(() => {
  close();
  window.removeEventListener?.('pointerdown', handlePointerDown, true);
  window.removeEventListener?.('keydown', handleKeydown);
  window.removeEventListener?.('scroll', handleScroll, true);
});
</script>

<template>
  <div class="relative inline-flex min-w-0 whitespace-normal">
    <button
      ref="chipRef"
      type="button"
      data-testid="user-line-review-set"
      class="inline-flex cursor-pointer items-center gap-1.5 rounded-full border px-3 py-1 text-xs transition-colors"
      :class="isDark
        ? 'border-lx-border-strong bg-lx-surface-elevated text-lx-secondary hover:border-lx-accent'
        : 'border-lx-border bg-lx-surface text-lx-secondary hover:border-lx-accent'"
      :aria-label="t('chat.message.lineReviewSetLabel')"
      :aria-expanded="active"
      @click="toggle"
    >
      <span>{{ t('chat.message.lineReviewSetLabel') }}</span>
      <span class="inline-flex items-center gap-1 text-lx-accent">
        <svg class="h-3.5 w-3.5 shrink-0" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true" focusable="false">
          <path stroke-linecap="round" stroke-linejoin="round" d="M21 15a2 2 0 0 1-2 2H7l-4 4V5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2z" />
        </svg>
        <span class="font-medium">{{ t('chat.message.lineReviewSetCount', {count}) }}</span>
      </span>
    </button>

    <Teleport to="body">
      <div
        v-if="active"
        ref="shellRef"
        data-testid="user-line-review-shell"
        class="fixed z-[95]"
        :style="{top: `${placement.top}px`, left: `${placement.left}px`}"
      >
        <UserLineReviewCard :items="props.items" @close="close" @open-file="openFile" />
      </div>
    </Teleport>
  </div>
</template>
