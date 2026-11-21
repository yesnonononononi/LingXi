<script setup lang="ts">
import {onBeforeUnmount, ref} from 'vue';
import {t} from '../../i18n';
import type {ChatInputSendButtonSlotProps} from '../../types/chatInputSlots';

/**
 * 全息指挥台 · 等离子发射/中止核心（输入框扩展包 `sendButton` 槽位）：
 * 严格遵循 ChatInputSendButtonSlotProps 二态单回调契约，点击仅触发一次 props.onSend。
 */
defineOptions({inheritAttrs: false});

const props = defineProps<ChatInputSendButtonSlotProps>();

const isBursting = ref(false);
let burstTimer: ReturnType<typeof setTimeout> | null = null;

function handleAction() {
  if (!props.armed) return;
  isBursting.value = false;
  if (burstTimer !== null) {
    clearTimeout(burstTimer);
  }
  requestAnimationFrame(() => {
    isBursting.value = true;
    burstTimer = setTimeout(() => {
      isBursting.value = false;
      burstTimer = null;
    }, 420);
  });
  props.onSend();
}

onBeforeUnmount(() => {
  if (burstTimer !== null) {
    clearTimeout(burstTimer);
    burstTimer = null;
  }
});
</script>

<template>
  <button
    type="button"
    data-slot="send-button"
    :disabled="!props.armed"
    :aria-label="props.isSending ? t('chat.input.stop') : t('chat.input.send')"
    :title="props.isSending ? t('chat.input.stop') : t('chat.input.sendTip')"
    class="lx-orbital-launch relative inline-flex items-center justify-center gap-1.5 h-8 px-3 rounded-xl border font-mono text-[11px] font-semibold tracking-wider uppercase outline-none select-none shrink-0 cursor-pointer disabled:cursor-not-allowed"
    :class="[
      props.isSending
        ? 'lx-orbital-launch--abort'
        : props.armed
          ? 'lx-orbital-launch--armed'
          : 'lx-orbital-launch--idle',
      isBursting ? 'lx-orbital-launch--burst' : ''
    ]"
    @click="handleAction"
  >
    <span v-if="isBursting" class="lx-orbital-shockwave" aria-hidden="true" />

    <template v-if="props.isSending">
      <span class="lx-orbital-abort-core w-2.5 h-2.5 rounded-[2px] bg-current shrink-0" aria-hidden="true" />
      <span>STOP</span>
    </template>

    <template v-else>
      <svg
        viewBox="0 0 24 24"
        class="lx-orbital-thruster w-3.5 h-3.5 shrink-0"
        fill="none"
        stroke="currentColor"
        stroke-width="2.2"
        stroke-linecap="round"
        stroke-linejoin="round"
        aria-hidden="true"
      >
        <path d="M5 12h13" />
        <path d="m13 6 6 6-6 6" />
      </svg>
      <span>SEND</span>
    </template>
  </button>
</template>

<style scoped>
.lx-orbital-launch {
  --lx-spring: linear(0, 0.016 0.5%, 0.226 2%, 1.116 5.4%, 1.25 8%, 0.96 15%, 1.02 25%, 1);
  transition:
    transform 420ms var(--lx-spring),
    background-color 180ms ease,
    border-color 180ms ease,
    color 180ms ease,
    box-shadow 220ms ease;
}

@supports not (transition-timing-function: linear(0, 1)) {
  .lx-orbital-launch {
    transition-timing-function: cubic-bezier(0.22, 1.28, 0.36, 1), ease, ease, ease, ease;
  }
}

.lx-orbital-launch--idle {
  border-color: var(--lx-border-faint);
  background: color-mix(in srgb, var(--lx-surface-sunken) 75%, transparent);
  color: var(--lx-text-faint);
  opacity: 0.55;
}

.lx-orbital-launch--armed {
  border-color: color-mix(in srgb, var(--lx-accent) 70%, white 18%);
  background: linear-gradient(
    135deg,
    var(--lx-accent),
    color-mix(in srgb, var(--lx-accent-hover) 82%, var(--lx-accent))
  );
  color: var(--lx-text-on-accent);
  box-shadow:
    0 4px 14px color-mix(in srgb, var(--lx-accent) 34%, transparent),
    inset 0 1px 0 color-mix(in srgb, white 28%, transparent);
}

.lx-orbital-launch--armed:hover {
  transform: translateY(-1.5px) scale(1.03);
  box-shadow:
    0 6px 20px color-mix(in srgb, var(--lx-accent) 46%, transparent),
    inset 0 1px 0 color-mix(in srgb, white 38%, transparent);
}

.lx-orbital-launch--armed:active {
  transform: translateY(0) scale(0.95);
}

.lx-orbital-thruster {
  transition: transform 220ms cubic-bezier(0.23, 1, 0.32, 1);
}

.lx-orbital-launch--armed:hover .lx-orbital-thruster {
  transform: translateX(2px);
}

.lx-orbital-launch--abort {
  border-color: color-mix(in srgb, var(--lx-danger) 65%, transparent);
  background: color-mix(in srgb, var(--lx-danger-soft) 90%, transparent);
  color: var(--lx-danger);
  box-shadow: 0 0 14px color-mix(in srgb, var(--lx-danger) 24%, transparent);
}

.lx-orbital-launch--abort:hover {
  transform: translateY(-1px) scale(1.02);
  background: color-mix(in srgb, var(--lx-danger) 22%, transparent);
}

.lx-orbital-launch--abort:active {
  transform: scale(0.95);
}

.lx-orbital-shockwave {
  position: absolute;
  inset: -2px;
  border-radius: inherit;
  border: 1.5px solid var(--lx-accent);
  pointer-events: none;
}

@media (prefers-reduced-motion: no-preference) {
  .lx-orbital-launch--abort .lx-orbital-abort-core {
    animation: lx-orbital-abort-pulse 1.6s ease-in-out infinite;
  }

  .lx-orbital-launch--burst .lx-orbital-shockwave {
    animation: lx-orbital-shockwave-out 420ms cubic-bezier(0.16, 1, 0.3, 1) forwards;
  }
}

@media (prefers-reduced-motion: reduce) {
  .lx-orbital-launch {
    transition: background-color 180ms ease, border-color 180ms ease, color 180ms ease;
  }
}

@keyframes lx-orbital-abort-pulse {
  0%, 100% {
    opacity: 0.7;
    transform: scale(0.92);
  }
  50% {
    opacity: 1;
    transform: scale(1.08);
  }
}

@keyframes lx-orbital-shockwave-out {
  from {
    opacity: 0.85;
    transform: scale(1);
  }
  to {
    opacity: 0;
    transform: scale(1.32);
  }
}
</style>
