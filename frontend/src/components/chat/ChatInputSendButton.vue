<script setup lang="ts">
/**
 * 输入框发送与取消按钮默认实现：
 * - 发送状态：强调色（`--lx-accent`）底 + `--lx-text-on-accent` 前景的右箭头。
 * - 取消状态：黑白强调色描边 + 柔和强调底 + 向内阴影，居中强调色小方块。
 * - 配色全部走 `--lx-*` 令牌，主题包只覆盖令牌即可；组件内不留裸色值。
 * - 去除弹弓手势拖拽、发射粒子、回弹及图标变形动画，采用利落的即时响应按钮。
 */
import {t} from '../../i18n';
import type {ChatInputSendButtonSlotProps} from '../../types/chatInputSlots';

defineOptions({ inheritAttrs: false });

const props = defineProps<ChatInputSendButtonSlotProps>();
</script>

<template>
  <button
    type="button"
    data-slot="send-button"
    :disabled="!props.armed"
    :aria-label="props.isSending ? t('chat.input.stop') : t('chat.input.send')"
    :title="props.isSending ? t('chat.input.stop') : t('chat.input.sendTip')"
    class="relative inline-flex items-center justify-center w-8 h-8 rounded-full outline-none select-none transition-colors duration-150 shrink-0 cursor-pointer disabled:cursor-not-allowed"
    :class="[
      props.isSending
        ? (props.isDark
          ? 'border-0 bg-lx-canvas hover:bg-lx-surface active:scale-95'
          : 'border border-lx-accent bg-lx-accent-soft shadow-[inset_0_1px_4px_color-mix(in_oklab,var(--lx-accent)_24%,transparent)] hover:bg-lx-accent/20 hover:border-lx-accent-hover active:scale-95')
        : props.armed
          ? 'bg-lx-accent hover:bg-lx-accent-hover active:bg-lx-accent active:scale-95 text-lx-on-accent shadow-xs'
          : 'bg-lx-accent/40 text-lx-on-accent cursor-not-allowed'
    ]"
    @click="props.onSend"
  >
    <!-- 取消状态：小方块居中，与描边同为黑白强调色令牌 -->
    <span
      v-if="props.isSending"
      class="w-2.5 h-2.5 rounded-[2px] bg-lx-accent"
      aria-hidden="true"
    />

    <!-- 发送状态：on-accent 前景的右箭头(->)；不覆盖父级前景，深浅主题都压在强调色底上 -->
    <svg
      v-else
      viewBox="0 0 24 24"
      class="w-4 h-4"
      fill="none"
      stroke="currentColor"
      stroke-width="2"
      stroke-linecap="round"
      stroke-linejoin="round"
      aria-hidden="true"
    >
      <path d="M5 12h14" />
      <path d="m13 6 6 6-6 6" />
    </svg>
  </button>
</template>
