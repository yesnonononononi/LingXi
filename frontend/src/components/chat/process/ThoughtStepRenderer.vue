<script setup lang="ts">
/**
 * 思考步骤 renderer：标题折叠 + 流式贴底框 + 回到底部入口。
 *
 * <p>根元素与 class 与原 `ProcessDetails.vue` 的 thought 分支逐字一致（DOM 契约）。</p>
 *
 * <p>折叠状态改为本地 `ref`：`ProcessDetails` 用 `:key="item.id"` 保证同 id 实例不被销毁，
 * 因此「按 id 键控」的语义与原来的 `Record<id, boolean>` 等价。</p>
 */
import {computed, inject, ref} from 'vue';
import type {ImageProcessItem} from '../../../utils/readImageTools';
import type {ThoughtStep} from '../../../types/chat';
import {formatThoughtTitle} from '../../../utils/toolRowUi';
import {PROCESS_SEGMENT_SCROLL_KEY} from '../../../types/processScroll';
import {t} from '../../../i18n';
import CollapseTransition from '../../common/CollapseTransition.vue';
import MarkdownRenderer from '../MarkdownRenderer.vue';
import type {ThinkingScrollApi} from './processRenderers';

const props = defineProps<{
  item: ImageProcessItem;
  isDark: boolean;
  /** 轮次是否仍在运行（`turn.status === 'RUNNING'`，无 turn 时取 `isComplete !== true`）。 */
  isRunningTurn: boolean;
  /** 消息原始完成标记：`false` 才允许「运行中的思考默认展开」（`undefined` 不展开）。 */
  isMessageComplete?: boolean;
  messageIsSuspended: boolean;
  scroll: ThinkingScrollApi;
  /** 虚拟列表托管的展开态（未传时回落组件本地 ref）。 */
  expanded?: boolean;
  /** 虚拟列表托管的展开切换回调。 */
  onToggleExpanded?: (next: boolean) => void;
}>();

/** 注册表只在 `item.step` 存在时匹配到本 renderer，故模板用 `v-if="step"` 收窄。 */
const step = computed<ThoughtStep | undefined>(() => props.item.step);

/** 折叠状态：默认收起；受控时由 ProcessDetails 按 item.id 托管（防虚拟滚动卸载丢失）。 */
const localExpanded = ref(false);
const isExpanded = computed(() => (props.expanded !== undefined ? props.expanded : localExpanded.value));

/** 标题动效（扫光 + 沙漏翻转）只在「运行中 + 未挂起 + 轮次在跑」时开启。 */
const isAnimating = computed(() => !!step.value && step.value.status === 'running'
  && !props.messageIsSuspended && props.isRunningTurn);

/** 流式行内单行摘要：仅在运行中且收起时展示最新尾部，结束后平滑淡出。 */
const inlinePreview = computed(() => {
  if (!isAnimating.value || isExpanded.value) return '';
  const raw = step.value?.content;
  if (!raw) return '';
  return raw.slice(-320).replace(/\s+/g, ' ').trim();
});

/** 上层过程框的「用户接管」通道；独立挂载（组件单测）时不存在。 */
const segmentScroll = inject(PROCESS_SEGMENT_SCROLL_KEY, null);

const toggle = (): void => {
  // 展开/收起改变的是过程框内容高度，属用户手势：先暂停外层自动贴底，别把刚展开的正文顶走。
  segmentScroll?.pauseAutoFollow();
  const next = !isExpanded.value;
  if (props.onToggleExpanded) {
    props.onToggleExpanded(next);
  } else {
    localExpanded.value = next;
  }
};
</script>

<template>
  <div v-if="step" data-slot="process-thought" class="text-lx-fs-lg">
    <button
      type="button"
      @click="toggle"
      :aria-expanded="isExpanded"
      data-testid="thought-step-toggle"
      class="w-full max-w-full min-w-0 font-medium flex items-center gap-1.5 cursor-pointer transition select-none py-0.5 text-left text-lx-muted hover:text-lx-secondary"
    >
      <svg
        :class="['w-3.5 h-3.5 transition-transform duration-200 shrink-0', isExpanded ? 'rotate-90' : '', isDark ? 'text-lx-primary' : 'text-lx-muted']"
        fill="none"
        stroke="currentColor"
        viewBox="0 0 24 24"
      >
        <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M9 5l7 7-7 7" />
      </svg>
      <svg
        class="lx-thinking-hourglass w-4 h-4 shrink-0"
        :class="{ 'is-done': !isAnimating }"
        viewBox="0 0 20 20"
        fill="none"
        data-testid="thinking-hourglass-icon"
        aria-hidden="true"
      >
        <g class="lx-hourglass-body">
          <path class="lx-hourglass-sand-top" d="M6.3 4.4 L13.7 4.4 L10 9.0 Z" />
          <path class="lx-hourglass-sand-bottom" d="M10 11.4 L13.8 16.7 L6.2 16.7 Z" />
          <path
            class="lx-hourglass-frame"
            d="M4.5 2.4 H15.5 M4.5 17.6 H15.5 M5.6 2.4 V4.8 C5.6 7.0 8.0 8.6 10 10 C8.0 11.4 5.6 13.0 5.6 15.2 V17.6 M14.4 2.4 V4.8 C14.4 7.0 12.0 8.6 10 10 C12.0 11.4 14.4 13.0 14.4 15.2 V17.6"
            stroke-width="1.5"
            stroke-linecap="round"
            stroke-linejoin="round"
          />
        </g>
      </svg>
      <span
        class="tracking-wide shrink-0"
        :class="{ 'lx-sweep-text': isAnimating }"
      >{{ formatThoughtTitle(step.title) }}</span>
      <Transition name="lx-thought-preview-fade">
        <span
          v-if="inlinePreview"
          data-testid="thought-inline-preview"
          class="lx-thought-inline-preview min-w-0 flex-1 overflow-hidden whitespace-nowrap flex justify-end text-lx-fs-md font-normal text-lx-faint ml-1"
        >
          <span class="shrink-0 min-w-full text-left">{{ inlinePreview }}</span>
        </span>
      </Transition>
    </button>

    <!-- 长思考保留滚动上限，避免撑满会话；上下间距放在被度量容器内部，消除折叠首尾帧 margin 塌陷跳变。 -->
    <CollapseTransition>
      <div v-if="isExpanded && step.content" class="relative">
        <div class="h-1.5" aria-hidden="true" />
        <div
          :ref="(el) => step && scroll.setBoxRef(step.id, el)"
          :class="[
            'thinking-content ml-1 border-l-[3px] pl-4 pr-2 max-h-72 overflow-y-auto scrollbar-thin select-text',
            isDark ? 'border-lx-border-strong' : 'border-lx-border'
          ]"
          @scroll="step && scroll.handleScroll(step.id, $event)"
        >
          <MarkdownRenderer :content="step.content" :is-dark="isDark" :thinking-text="true" :streaming="isAnimating"
            :reveal-initial="isAnimating"
            @content-rendered="scroll.isFollowing(step.id) && scroll.scrollToBottom(step.id)" />
        </div>
        <div class="h-1.5" aria-hidden="true" />
        <!-- 用户上滑看前文后，新分片不再抢滚动位置；给一个一键回到底部的入口。
             只在仍在流式的思考上出现 —— 已定型的内容停在顶部是正常的，不该催人回底部。 -->
        <button
          v-if="step.status === 'running' && !scroll.isFollowing(step.id)"
          type="button"
          @click="scroll.scrollToBottom(step.id)"
          class="absolute bottom-2 right-2 flex items-center gap-1 rounded-full border border-lx-border bg-lx-surface-elevated px-2 py-1 text-lx-fs-sm leading-none text-lx-muted hover:text-lx-primary shadow-sm transition-colors cursor-pointer"
        >
          <svg class="w-3 h-3" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
            <path stroke-linecap="round" stroke-linejoin="round" d="M12 5v13M6 12l6 6 6-6" />
          </svg>
          {{ t('chat.message.backToBottom') }}
        </button>
      </div>
    </CollapseTransition>
  </div>
</template>
