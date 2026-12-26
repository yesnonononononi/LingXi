<script setup lang="ts">
/** 正文文本和结构化图片共用一个入口，历史与实时不重复实现。 */
import {computed, ref, watch} from 'vue';
import MarkdownRenderer from './MarkdownRenderer.vue';
import MessageImage from './MessageImage.vue';
import {mediaUrl} from '../../utils/apiToken';
import {t} from '../../i18n';
import type {ChatMessageBodySlotProps} from '../../types/chatMessageSlots';

const props = defineProps<ChatMessageBodySlotProps>();
const isStreaming = computed(() => Boolean(props.isThinking && !props.message.isComplete && !props.message.isSuspended));
// 从过程区升级为正文的文本已在屏幕稳定展示，挂载正文时不再重播首包淡入，避免一瞬间闪烁。
const revealInitial = computed(() => isStreaming.value && !props.message.turnState?.bodyPromotedFromProcess);
// 重试期间唯一的状态提示是 ModelRetryNotice（与 resolveAwaitModelResponse 第 4 条守卫同源）。
const statusPlaceholder = computed(() => !props.message.modelRetry);

/**
 * 流式正文单调最小高度底线：
 * 仅在流式输出期间生效，避免 Markdown 语法闭合重排或渐进淡入节点回收引起瞬时缩高，
 * 导致浏览器向下钳制外层容器 scrollTop、整片消息瞬间下沉抖动。流式结束或列宽变化立即释放。
 */
const bodyRootRef = ref<HTMLElement | null>(null);
const streamingHeightFloor = ref(0);
let floorWidth = 0;
let floorObserver: ResizeObserver | null = null;

const resetHeightFloor = (): void => {
  streamingHeightFloor.value = 0;
  floorWidth = 0;
};

const detachFloorObserver = (): void => {
  floorObserver?.disconnect();
  floorObserver = null;
};

const syncHeightFloor = (): void => {
  const el = bodyRootRef.value;
  if (!el || !isStreaming.value || typeof el.getBoundingClientRect !== 'function') {
    resetHeightFloor();
    return;
  }
  const width = el.clientWidth;
  if (floorWidth > 0 && width > 0 && Math.abs(width - floorWidth) > 0.5) {
    streamingHeightFloor.value = 0;
    floorWidth = width;
    return;
  }
  if (width > 0) floorWidth = width;
  const height = el.getBoundingClientRect().height;
  if (height > streamingHeightFloor.value + 0.5) {
    streamingHeightFloor.value = Math.ceil(height);
  }
};

watch([isStreaming, bodyRootRef, () => props.message.id], ([streaming, el], [, , prevId], onCleanup) => {
  detachFloorObserver();
  if (!streaming || !el) {
    resetHeightFloor();
    return;
  }
  if (prevId !== undefined && prevId !== props.message.id) {
    resetHeightFloor();
  }
  syncHeightFloor();
  if (typeof ResizeObserver !== 'undefined') {
    floorObserver = new ResizeObserver(syncHeightFloor);
    floorObserver.observe(el);
  }
  onCleanup(detachFloorObserver);
}, {flush: 'post', immediate: true});

const streamingFloorStyle = computed(() => (
  isStreaming.value && streamingHeightFloor.value > 0
    ? {minHeight: `${streamingHeightFloor.value}px`}
    : undefined
));
</script>

<template>
  <div ref="bodyRootRef" class="w-full" :style="streamingFloorStyle">
    <MarkdownRenderer
      v-if="props.message.content || !props.message.responseImageUrls?.length"
      :content="props.message.content"
      :is-dark="props.isDark"
      :is-thinking="props.isThinking"
      :streaming="isStreaming"
      :smooth-streaming="true"
      :reveal-initial="revealInitial"
      :status-placeholder="statusPlaceholder"
    />
    <div v-if="props.message.responseImageUrls?.length" class="flex flex-wrap gap-3" data-testid="response-images">
      <MessageImage v-for="(url, index) in props.message.responseImageUrls" :key="url"
        :src="mediaUrl(url)"
        :alt="t('chat.message.generatedImageIndex', {index: index + 1})" />
    </div>
  </div>
</template>
