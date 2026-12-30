<script setup lang="ts">
/** 正文文本和结构化图片共用一个入口，历史与实时不重复实现。 */
import {computed} from 'vue';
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
</script>

<template>
  <div class="w-full">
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
