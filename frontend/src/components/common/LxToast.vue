<script setup lang="ts">
import {type ToastType, useToast} from '../../composables/useToast'

const {toasts, dismiss} = useToast()

/** 语气只换强调色：底色与边框形状保持统一，提示不该因为类型不同而跳一档视觉重量。 */
const TONE_CLASS: Readonly<Record<ToastType, string>> = Object.freeze({
  info: 'border-lx-border-faint text-lx-primary dark:border-lx-border-subtle',
  success: 'border-lx-success/40 text-lx-success',
  danger: 'border-lx-danger/40 text-lx-danger',
})
</script>

<template>
  <!-- 全局唯一一份提示层：挂在 App 根部，任何组件 toast() 都渲染到这里 -->
  <div
    class="pointer-events-none fixed inset-x-0 z-[100000] flex flex-col items-center gap-2 px-4"
    style="top: calc(var(--lx-titlebar-height, 0px) + 12px)"
    aria-live="polite"
  >
    <TransitionGroup name="lx-toast">
      <button
        v-for="item in toasts"
        :key="item.id"
        type="button"
        :role="item.type === 'danger' ? 'alert' : 'status'"
        :data-toast-type="item.type"
        class="pointer-events-auto max-w-[min(560px,90vw)] cursor-pointer rounded-xl border bg-lx-surface/95 px-3.5 py-2 text-left text-xs shadow-lx-2 backdrop-blur-sm transition-colors sm:text-sm"
        :class="TONE_CLASS[item.type]"
        @click="dismiss(item.id)"
      >
        {{ item.message }}
      </button>
    </TransitionGroup>
  </div>
</template>

<style scoped>
/* 进出场只动透明度与位移：提示是打断性元素，任何弹跳都会抢走正文注意力 */
.lx-toast-enter-active,
.lx-toast-leave-active {
  transition: opacity 180ms ease, transform 180ms ease;
}

.lx-toast-enter-from,
.lx-toast-leave-to {
  opacity: 0;
  transform: translateY(-6px);
}
</style>
