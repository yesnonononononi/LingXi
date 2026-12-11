<script setup lang="ts">
import {useToast} from '../../composables/useToast'

const {toasts, dismiss} = useToast()
</script>

<template>
  <!-- 全局唯一一份提示层：挂在 App 根部，任何组件 toast() 都渲染到这里 -->
  <div
    class="pointer-events-none fixed inset-x-0 z-[9999] flex flex-col items-center gap-2 px-4"
    style="top: calc(var(--lx-titlebar-height, 0px) + 12px)"
    role="status"
    aria-live="polite"
  >
    <TransitionGroup name="lx-toast">
      <button
        v-for="item in toasts"
        :key="item.id"
        type="button"
        class="pointer-events-auto max-w-[min(560px,90vw)] cursor-pointer rounded-xl border px-3.5 py-2 text-left text-xs shadow-lx-2 backdrop-blur-sm transition-colors sm:text-sm"
        :class="item.type === 'danger'
          ? 'border-lx-danger/40 bg-lx-surface/95 text-lx-danger'
          : 'border-lx-border-faint bg-lx-surface/95 text-lx-primary dark:border-lx-border-subtle'"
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
