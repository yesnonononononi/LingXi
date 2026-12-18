<script setup lang="ts">
/**
 * 暂停态发送按钮 hover 时淡入的恢复动作条：继续 / 发送 / 入队。
 *
 * <p>动作本体在输入区（正文、附件与待发送队列都在那里），这里只做呈现与意图上报。
 * 「发送」与「继续」的差别只有一项：要不要把输入框正文作为补充要求随恢复一起提交。</p>
 */
import {t} from '../../i18n';
import {TOOL_BTN} from '../../utils/promptBarStyles';

defineProps<{
  /** 恢复或入队在途：动作都等受理回执，期间整体禁用，避免连点两次。 */
  busy: boolean;
  /** 输入框有正文：无正文时「发送」不出现。 */
  hasText: boolean;
  /** 有可入队的内容（含附件）：与输入区的入队判据同源，无内容时「入队」不出现。 */
  canEnqueue: boolean;
}>();

const emit = defineEmits<{(e: 'resume'): void; (e: 'send'): void; (e: 'enqueue'): void}>();

/** 主动作「继续」：强调色底，与发送按钮共用同一套令牌。 */
const PRIMARY_BTN = 'inline-flex h-7 shrink-0 items-center rounded-lg border-0 bg-lx-accent px-2.5 text-lx-fs-md font-medium text-lx-on-accent outline-none cursor-pointer transition-colors hover:bg-lx-accent-hover disabled:opacity-50 disabled:cursor-not-allowed';
</script>

<template>
  <!-- 显隐交给 CSS：鼠标进入发送按钮（外层 group）或键盘聚焦到条内按钮即淡入。
       底部透明内边距是鼠标桥：指针从按钮挪到条上不会因为跨过空隙而收起。 -->
  <div
    data-testid="paused-actions"
    data-slot="chat-input-paused-actions"
    class="absolute bottom-full right-0 z-50 pb-2 opacity-0 translate-y-1 pointer-events-none transition-[opacity,transform] duration-150 ease-out motion-reduce:transition-none focus-within:opacity-100 focus-within:translate-y-0 focus-within:pointer-events-auto group-hover:opacity-100 group-hover:translate-y-0 group-hover:pointer-events-auto"
  >
    <div
      role="group"
      :aria-label="t('chat.controls.pausedActions.label')"
      class="flex items-center gap-1 rounded-[14px] border border-lx-border-subtle lx-material-popover p-1"
    >
      <button
        type="button"
        data-testid="paused-action-resume"
        :class="PRIMARY_BTN"
        :disabled="busy"
        :title="t('chat.controls.pausedActions.resumeTip')"
        @click="emit('resume')"
      >{{ t('chat.controls.pausedActions.resume') }}</button>
      <button
        v-if="hasText"
        type="button"
        data-testid="paused-action-send"
        :class="TOOL_BTN"
        :disabled="busy"
        :title="t('chat.controls.pausedActions.sendTip')"
        @click="emit('send')"
      >{{ t('chat.controls.pausedActions.send') }}</button>
      <button
        v-if="canEnqueue"
        type="button"
        data-testid="paused-action-enqueue"
        :class="TOOL_BTN"
        :disabled="busy"
        :title="t('chat.controls.pausedActions.enqueueTip')"
        @click="emit('enqueue')"
      >{{ t('chat.controls.pausedActions.enqueue') }}</button>
    </div>
  </div>
</template>
