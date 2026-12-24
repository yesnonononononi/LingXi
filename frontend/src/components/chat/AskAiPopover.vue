<script setup lang="ts">
/**
 * 「问 AI」浮层：展示选区释义与追问对话流，鼠标附近就地弹出。
 *
 * <p>三个必须做对的地方（与全站右键菜单同源）：① 用 `popover="manual"` 进 top layer，
 * 否则任何带 `filter` / `transform` 的祖先既会拖走 `fixed` 坐标又会裁掉它；② 必须先进 top layer
 * 再测量 —— 没 `showPopover()` 的 popover 是 `display: none`，量出来是 0 尺寸；③ 落位后实测一轮包围盒
 * 纠偏，别自己算视口坐标。</p>
 *
 * <p>状态在 {@link ../../composables/useAskAi}，这里只负责视觉与关闭交互。</p>
 */
import {computed, nextTick, onBeforeUnmount, onMounted, ref, watch} from 'vue';
import {t} from '../../i18n';
import {useAskAi} from '../../composables/useAskAi';
import {useCopyFeedback} from '../../composables/useCopyFeedback';
import {useTheme} from '../../composables/useTheme';
import {clampMenuPosition} from '../../utils/contextMenu';
import {resolveViewportSize} from '../../utils/viewport';
import {correctMenuPosition} from '../common/actionMenuPosition';
import LxInput from '../common/LxInput.vue';
import MarkdownRenderer from './MarkdownRenderer.vue';

const {state, askFollowUp, clearConversation, closeAskAi} = useAskAi();
const {isDark} = useTheme();
const {isCopied, copy} = useCopyFeedback();

// 注意：question 在浮层内的作用域独立于实现细节：追问文本已在后端，复制按钮取的是「最后一条回答」
const question = ref('');
const panelRef = ref<HTMLElement | null>(null);
/** 实测尺寸后夹取到的落点；未测量前先用右键坐标顶上，避免闪一帧。 */
const position = ref({x: 0, y: 0});
/** 用户是否手动拖过浮层：拖过后内容撑高或窗口缩放只在当前落点附近夹取，不再弹回右键原位。 */
const hasDragged = ref(false);
const isDragging = ref(false);
let dragOrigin: {pointerX: number; pointerY: number; startX: number; startY: number} | null = null;

/** 标题只展示一小段选区：完整原文已在请求体里，浮层不需要再铺一遍。 */
const headline = computed(() => {
  const text = state.selection.replace(/\s+/g, ' ').trim();
  return text.length > 40 ? `${text.slice(0, 40)}…` : text;
});

/** 最后一条回答：复制按钮只复制它，不用把整段对话流搬进剪贴板。 */
const lastAnswer = computed(() => state.turns[state.turns.length - 1]?.answer ?? '');

/** 按实测尺寸把浮层夹进视口（贴右/下边缘时往回收，绝不露到视口外）。 */
const syncPosition = (): void => {
  const element = panelRef.value;
  if (!element || isDragging.value) {
    return;
  }
  const rect = element.getBoundingClientRect();
  const anchor = hasDragged.value ? position.value : {x: state.x, y: state.y};
  position.value = clampMenuPosition(
    anchor,
    {width: rect.width, height: rect.height},
    resolveViewportSize()
  );
};

const handleDragMove = (event: PointerEvent): void => {
  const element = panelRef.value;
  if (!dragOrigin || !element) {
    return;
  }
  const rect = element.getBoundingClientRect();
  hasDragged.value = true;
  position.value = clampMenuPosition(
    {
      x: dragOrigin.startX + (event.clientX - dragOrigin.pointerX),
      y: dragOrigin.startY + (event.clientY - dragOrigin.pointerY),
    },
    {width: rect.width, height: rect.height},
    resolveViewportSize()
  );
};

const stopDragging = (): void => {
  if (!isDragging.value && !dragOrigin) {
    return;
  }
  isDragging.value = false;
  dragOrigin = null;
  window.removeEventListener('pointermove', handleDragMove);
  window.removeEventListener('pointerup', stopDragging);
  window.removeEventListener('pointercancel', stopDragging);
};

const startDragging = (event: PointerEvent): void => {
  if (event.button !== 0) {
    return;
  }
  if ((event.target as HTMLElement | null)?.closest('button')) {
    return;
  }
  event.preventDefault();
  dragOrigin = {
    pointerX: event.clientX,
    pointerY: event.clientY,
    startX: position.value.x,
    startY: position.value.y,
  };
  isDragging.value = true;
  window.addEventListener('pointermove', handleDragMove);
  window.addEventListener('pointerup', stopDragging);
  window.addEventListener('pointercancel', stopDragging);
};

/** 进 top layer：必须早于测量，否则量到的是隐藏状态下的 0 尺寸。 */
const showPopover = (): void => {
  const element = panelRef.value;
  if (!element || element.matches(':popover-open')) {
    return;
  }
  element.showPopover();
};

/** 落位后再校一轮：带滤镜的祖先会给 fixed 造包含块，偏量实测一次补回去。 */
const settlePosition = async (): Promise<void> => {
  syncPosition();
  await nextTick();
  const element = panelRef.value;
  if (!element) {
    return;
  }
  const painted = element.getBoundingClientRect();
  const corrected = correctMenuPosition(
    {left: position.value.x, top: position.value.y},
    {left: painted.left, top: painted.top}
  );
  if (corrected.left !== position.value.x || corrected.top !== position.value.y) {
    position.value = {x: corrected.left, y: corrected.top};
  }
};

/**
 * 内容长高后重新夹取。
 *
 * <p>落位那一刻还是 loading 态，浮层只有一行字；答案渲染完会撑到 `max-h` 上限。
 * 不再算一次的话，长出来的部分直接溢出视口 —— 被任务栏切掉的就是这一截。</p>
 */
let resizeObserver: ResizeObserver | null = null;

/** 盯住浮层自身尺寸：内容一次到位、二次渲染、字体加载都会触发。 */
const observePanelSize = (): void => {
  resizeObserver?.disconnect();
  const element = panelRef.value;
  if (!element || typeof ResizeObserver === 'undefined') {
    return;
  }
  resizeObserver = new ResizeObserver(() => {
    void settlePosition();
  });
  resizeObserver.observe(element);
};

watch(
  () => [state.open, state.x, state.y] as const,
  async ([open]) => {
    stopDragging();
    hasDragged.value = false;
    if (!open) {
      resizeObserver?.disconnect();
      resizeObserver = null;
      question.value = '';
      return;
    }
    position.value = {x: state.x, y: state.y};
    await nextTick();
    showPopover();
    await settlePosition();
    observePanelSize();
  },
  {immediate: true}
);

/** 追问：把输入框里的字交给后端，失败时还回输入框，免得用户重打一遍。 */
const submitFollowUp = async (): Promise<void> => {
  const text = question.value.trim();
  if (!text || state.loading) {
    return;
  }
  question.value = '';
  await askFollowUp(text);
  if (state.error) {
    question.value = text;
  }
};

/** 清除当前对话：输入框一并清空。 */
const clearConversationClick = (): void => {
  question.value = '';
  clearConversation();
};

/** 窗口尺寸变了，夹取依据也得跟着变（浮层比窗口还高时尤其明显）。 */
const handleViewportResize = (): void => {
  if (state.open) {
    void settlePosition();
  }
};

/**
 * Esc 关闭：捕获阶段拦下，避免同一次按键顺带触发别的快捷键。
 *
 * <p>浮层**只有两个销毁入口**：Esc 与右上角的关闭按钮。点空白处不关 ——
 * 用户正在读释义，手滑点一下正文就整块消失，比关不掉更烦人。</p>
 */
const handleKeydown = (event: KeyboardEvent): void => {
  if (!state.open || event.key !== 'Escape') {
    return;
  }
  event.preventDefault();
  event.stopPropagation();
  closeAskAi();
};

onMounted(() => {
  document.addEventListener('keydown', handleKeydown, true);
  window.addEventListener('resize', handleViewportResize);
});

onBeforeUnmount(() => {
  stopDragging();
  document.removeEventListener('keydown', handleKeydown, true);
  window.removeEventListener('resize', handleViewportResize);
  resizeObserver?.disconnect();
  resizeObserver = null;
  // 组件随页面卸载，浮层状态跟着收掉；否则它挂在 body 上会飘到别的页面去
  closeAskAi();
});
</script>

<template>
  <Teleport to="body">
    <div
      v-if="state.open"
      ref="panelRef"
      role="dialog"
      aria-live="polite"
      data-slot="ask-ai-popover"
      popover="manual"
      class="lx-ask-ai fixed z-[1000] flex w-[22rem] max-w-[calc(100vw-1rem)] flex-col overflow-hidden rounded-lx-md border lx-material-popover border-lx-border-strong"
      :style="{left: position.x + 'px', top: position.y + 'px'}"
    >
      <div
        class="flex items-start gap-2 border-b border-lx-border-subtle px-3 py-2 select-none"
        :class="isDragging ? 'cursor-grabbing' : 'cursor-grab'"
        data-testid="ask-ai-drag-handle"
        @pointerdown="startDragging"
      >
        <div class="min-w-0 flex-1">
          <div class="text-lx-fs-sm text-lx-faint">{{ t('chat.askAi.title') }}</div>
          <div class="truncate text-lx-fs-md text-lx-primary" data-testid="ask-ai-selection" :title="state.selection">{{ headline }}</div>
        </div>
        <button
          type="button"
          data-testid="ask-ai-close"
          class="shrink-0 cursor-pointer rounded-lx-sm p-1 text-lx-muted transition-colors hover:bg-lx-surface-selected hover:text-lx-primary"
          :aria-label="t('chat.askAi.close')"
          @pointerdown.stop
          @click="closeAskAi"
        >
          <svg class="h-3.5 w-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24">
            <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M6 18L18 6M6 6l12 12"/>
          </svg>
        </button>
      </div>

      <div class="max-h-[50vh] overflow-y-auto px-3 py-2 text-lx-fs-md text-lx-secondary" data-testid="ask-ai-body">
        <div
          v-for="(turn, index) in state.turns"
          :key="index"
          class="space-y-1"
          :class="index > 0 ? 'mt-2 border-t border-lx-border-subtle pt-2' : ''"
          data-testid="ask-ai-turn"
        >
          <div v-if="turn.question" class="text-lx-fs-sm text-lx-faint" data-testid="ask-ai-question">{{ turn.question }}</div>
          <MarkdownRenderer :content="turn.answer" :is-dark="isDark"/>
        </div>
        <div v-if="state.loading" class="mt-2 flex items-center gap-2 text-lx-muted" role="status">
          <span class="h-3 w-3 animate-spin rounded-full border border-lx-border-strong border-t-lx-accent"></span>
          {{ t('chat.askAi.loading') }}
        </div>
        <div v-if="state.error" class="mt-2 text-lx-warning" data-testid="ask-ai-error">{{ state.error }}</div>
      </div>

      <div class="flex flex-col gap-1.5 border-t border-lx-border-subtle px-3 py-2">
        <div class="flex items-center gap-1.5">
          <LxInput
            v-model="question"
            size="sm"
            variant="field"
            class="min-w-0 flex-1"
            data-testid="ask-ai-question"
            :placeholder="t('chat.askAi.askPlaceholder')"
            :label="t('chat.askAi.askPlaceholder')"
            :disabled="state.loading"
            @keydown.enter.prevent="submitFollowUp"
          />
          <button
            type="button"
            data-testid="ask-ai-ask"
            class="shrink-0 rounded-lx-sm px-2 py-1 text-lx-fs-sm text-lx-muted transition-colors hover:bg-lx-surface-selected hover:text-lx-primary disabled:cursor-not-allowed disabled:opacity-50 disabled:hover:bg-transparent disabled:hover:text-lx-muted"
            :disabled="state.loading || !question.trim()"
            @click="submitFollowUp"
          >{{ t('chat.askAi.ask') }}</button>
        </div>
        <div class="flex items-center justify-end gap-1">
          <button
            type="button"
            data-testid="ask-ai-clear"
            class="rounded-lx-sm px-2 py-1 text-lx-fs-sm text-lx-muted transition-colors hover:bg-lx-surface-selected hover:text-lx-primary disabled:cursor-not-allowed disabled:opacity-50 disabled:hover:bg-transparent disabled:hover:text-lx-muted"
            :disabled="state.loading || state.turns.length === 0"
            @click="clearConversationClick"
          >{{ t('chat.askAi.clear') }}</button>
          <button
            v-if="!state.loading && lastAnswer"
            type="button"
            data-testid="ask-ai-copy"
            class="rounded-lx-sm px-2 py-1 text-lx-fs-sm text-lx-muted transition-colors hover:bg-lx-surface-selected hover:text-lx-primary"
            @click="copy(lastAnswer)"
          >{{ isCopied ? t('common.copied') : t('chat.askAi.copy') }}</button>
        </div>
      </div>
    </div>
  </Teleport>
</template>

<style scoped>
/*
 * popover 的 UA 默认样式是「inset: 0 + margin: auto」，会把内联的 left/top 顶掉；
 * 位置只由 left/top 决定。
 */
.lx-ask-ai {
  inset: auto;
  margin: 0;
}
</style>
