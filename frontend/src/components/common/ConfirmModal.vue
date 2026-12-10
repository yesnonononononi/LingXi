<script setup lang="ts">
import {computed, nextTick, onMounted, onUnmounted, ref, watch} from 'vue'
import LxModal from './LxModal.vue'
import {useConfirm} from '../../composables/useConfirm'
import {t} from '../../i18n'

const { state, handleConfirm, handleCancel } = useConfirm()
const cancelButton = ref<HTMLButtonElement | null>(null)
watch(() => state.value.isOpen, async open => {
  if (open && state.value.options.preview !== undefined) {
    await nextTick()
    cancelButton.value?.focus()
  }
})

const typeConfig = computed(() => {
  const t = state.value.options.type || 'info'
  switch (t) {
    case 'danger':
      return {
        iconBg: 'bg-lx-danger-soft dark:bg-lx-danger/40 text-lx-danger dark:text-lx-danger',
        confirmBtn: 'bg-lx-danger hover:bg-lx-danger-hover active:bg-lx-danger-hover text-lx-on-accent'
      }
    case 'warning':
      return {
        iconBg: 'bg-lx-warning-soft dark:bg-lx-warning/40 text-lx-warning dark:text-lx-warning',
        confirmBtn: 'bg-lx-warning hover:bg-lx-warning-hover active:bg-lx-warning-hover text-lx-on-accent'
      }
    case 'success':
      return {
        iconBg: 'bg-lx-success-soft dark:bg-lx-success/40 text-lx-success dark:text-lx-success',
        confirmBtn: 'bg-lx-success hover:bg-lx-success-hover active:bg-lx-success-hover text-lx-on-accent'
      }
    case 'info':
    default:
      return {
        iconBg: 'bg-lx-accent-soft dark:bg-lx-accent/40 text-lx-accent dark:text-lx-accent',
        confirmBtn: 'bg-lx-accent hover:bg-lx-accent-hover active:bg-lx-accent text-lx-on-accent'
      }
  }
})

/** 面板尺寸/配色；Esc 关闭交给 LxModal（closeOnEsc 默认 true → emit close → handleCancel） */
const panelClass = computed(() =>
  [
    'w-full max-h-[90vh] bg-lx-surface dark:bg-lx-panel-surface rounded-2xl shadow-lx-2 border border-lx-border-faint dark:border-lx-border-subtle p-5 sm:p-5.5 flex flex-col gap-4 transform transition-all duration-200',
    state.value.options.preview !== undefined ? 'max-w-[640px]' : 'max-w-[360px]',
  ].join(' ')
)

const handleKeyDown = (e: KeyboardEvent) => {
  if (!state.value.isOpen) return
  // 进行中态只负责告知，不接受任何键盘确认
  if (state.value.options.loading) return
  // Esc 由 LxModal 统一承担（避免两处各自监听导致双重触发），这里只管 Enter 确认
  if (e.key === 'Enter') {
    handleConfirm()
  }
}

onMounted(() => {
  window.addEventListener('keydown', handleKeyDown)
})

onUnmounted(() => {
  window.removeEventListener('keydown', handleKeyDown)
})
</script>

<template>
  <LxModal
    :open="state.isOpen"
    overlay-class="z-[99999] bg-lx-surface-hover backdrop-blur-sm transition-all duration-200 select-none"
    :panel-class="panelClass"
    :aria-label="state.options.title || t('common.confirmTitle')"
    transition-name="lx-modal"
    @close="handleCancel"
  >
    <!-- Top: Icon & Text content -->
    <div class="flex items-start gap-3.5">
      <!-- Compact Type Icon -->
      <div
        class="w-9 h-9 rounded-xl flex items-center justify-center flex-shrink-0"
        :class="typeConfig.iconBg"
      >
        <!-- Danger Icon -->
        <svg
          v-if="state.options.type === 'danger'"
          class="w-5 h-5"
          fill="none"
          viewBox="0 0 24 24"
          stroke="currentColor"
          stroke-width="2"
        >
          <path
            stroke-linecap="round"
            stroke-linejoin="round"
            d="M12 9v3.75m-9.303 3.376c-.866 1.5.217 3.374 1.948 3.374h14.71c1.73 0 2.813-1.874 1.948-3.374L13.949 3.378c-.866-1.5-3.032-1.5-3.898 0L2.697 16.126zM12 15.75h.007v.008H12v-.008z"
          />
        </svg>

        <!-- Warning Icon -->
        <svg
          v-else-if="state.options.type === 'warning'"
          class="w-5 h-5"
          fill="none"
          viewBox="0 0 24 24"
          stroke="currentColor"
          stroke-width="2"
        >
          <path
            stroke-linecap="round"
            stroke-linejoin="round"
            d="M12 9v3.75m9-.75a9 9 0 11-18 0 9 9 0 0118 0zm-9 3.75h.008v.008H12v-.008z"
          />
        </svg>

        <!-- Success Icon -->
        <svg
          v-else-if="state.options.type === 'success'"
          class="w-5 h-5"
          fill="none"
          viewBox="0 0 24 24"
          stroke="currentColor"
          stroke-width="2"
        >
          <path
            stroke-linecap="round"
            stroke-linejoin="round"
            d="M9 12.75L11.25 15 15 9.75M21 12a9 9 0 11-18 0 9 9 0 0118 0z"
          />
        </svg>

        <!-- Info Icon -->
        <svg
          v-else
          class="w-5 h-5"
          fill="none"
          viewBox="0 0 24 24"
          stroke="currentColor"
          stroke-width="2"
        >
          <path
            stroke-linecap="round"
            stroke-linejoin="round"
            d="M11.25 11.25l.041-.02a.75.75 0 011.063.852l-.708 2.836a.75.75 0 001.063.853l.041-.021M21 12a9 9 0 11-18 0 9 9 0 0118 0zm-9-3.75h.008v.008H12V8.25z"
          />
        </svg>
      </div>

      <!-- Title & Description -->
      <div class="flex-1 min-w-0 pt-0.5">
        <h3 class="text-base font-semibold text-lx-primary dark:text-lx-primary-soft">
          {{ state.options.title || t('common.confirmTitle') }}
        </h3>
        <p class="mt-1 text-xs sm:text-sm text-lx-muted leading-relaxed break-words whitespace-pre-line">
          {{ state.options.content }}
        </p>
        <p
          v-if="state.options.warning"
          data-testid="confirm-warning"
          class="mt-1.5 text-xs sm:text-sm text-lx-danger leading-relaxed break-words whitespace-pre-line"
        >
          {{ state.options.warning }}
        </p>
      </div>
    </div>

    <pre
      v-if="state.options.preview !== undefined"
      data-testid="confirm-preview"
      class="min-h-0 overflow-y-auto max-h-[55vh] whitespace-pre-wrap break-words [overflow-wrap:anywhere] select-text rounded-xl border border-lx-border dark:border-lx-border-subtle bg-lx-canvas-subtle dark:bg-lx-surface-hover p-4 text-sm leading-relaxed font-sans text-lx-primary-soft"
    >{{ state.options.preview }}</pre>

    <!-- Bottom Action Buttons：进行中态不给按钮，避免用户以为还能取消 -->
    <div class="flex items-center justify-end gap-2.5 pt-1">
      <div
        v-if="state.options.loading"
        data-testid="confirm-loading"
        class="flex items-center gap-2 text-xs sm:text-sm text-lx-muted"
      >
        <span
          class="w-3.5 h-3.5 rounded-full border-2 border-lx-muted/40 border-t-transparent animate-spin"
          aria-hidden="true"
        ></span>
        <span>{{ t('common.processing') }}</span>
      </div>

      <template v-else>
        <button
          v-if="state.options.showCancel"
          ref="cancelButton"
          type="button"
          class="px-3.5 py-1.5 text-xs sm:text-sm font-medium text-lx-tertiary hover:text-lx-primary dark:hover:text-lx-primary bg-lx-surface-sunken hover:bg-lx-surface-active/80 dark:bg-lx-surface-hover dark:hover:bg-lx-surface-hover rounded-xl border border-lx-border/80 dark:border-lx-border-subtle transition-colors focus:outline-none cursor-pointer active:scale-95"
          @click="handleCancel"
        >
          {{ state.options.cancelText || t('common.cancel') }}
        </button>

        <button
          type="button"
          class="px-4 py-1.5 text-xs sm:text-sm font-medium rounded-xl transition-colors focus:outline-none cursor-pointer active:scale-95 shadow-sm"
          :class="typeConfig.confirmBtn"
          @click="handleConfirm"
        >
          {{ state.options.confirmText || t('common.confirm') }}
        </button>
      </template>
    </div>
  </LxModal>
</template>
