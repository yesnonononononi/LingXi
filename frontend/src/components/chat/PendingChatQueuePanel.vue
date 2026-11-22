<script setup lang="ts">
import type {PendingTaskEntry} from '../../types/chat';
import type {PendingChatQueueState} from '../../types/taskProgressSlots';
import {t} from '../../i18n';

defineProps<{
  pendingQueue: PendingChatQueueState;
  isDark?: boolean;
}>();

const emit = defineEmits<{
  (e: 'edit', entry: PendingTaskEntry): void;
  (e: 'restore', entry: PendingTaskEntry): void;
}>();
</script>

<template>
  <section
    v-if="pendingQueue.snapshot.value?.entries.length"
    class="w-full rounded-2xl border px-3.5 py-2.5 text-sm backdrop-blur-md transition-colors duration-200"
    :class="isDark
      ? 'border-lx-border-subtle bg-lx-canvas/90 text-lx-primary-soft shadow-lx-2'
      : 'border-lx-border/85 bg-lx-surface-hover text-lx-primary-soft shadow-lx-2'"
    :aria-label="t('chat.pending.title')"
  >
    <div class="flex items-center justify-between gap-2">
      <div class="flex items-center gap-2 min-w-0">
        <span
          class="inline-flex h-5 w-5 shrink-0 items-center justify-center rounded-lg"
          :class="pendingQueue.snapshot.value.paused
            ? (isDark ? 'bg-lx-warning/15 text-lx-warning' : 'bg-lx-warning/10 text-lx-warning')
            : (isDark ? 'bg-lx-surface-hover text-lx-tertiary' : 'bg-lx-surface-sunken text-lx-tertiary')"
          aria-hidden="true"
        >
          <svg class="h-3.5 w-3.5" viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">
            <path d="M2.5 4.5h11M2.5 8h7.5M2.5 11.5h5" />
            <circle cx="12.5" cy="10.5" r="2.2" />
          </svg>
        </span>
        <h3
          class="text-xs font-medium tracking-tight"
          :class="isDark ? 'text-lx-tertiary' : 'text-lx-tertiary'"
        >{{ t('chat.pending.count', {count: pendingQueue.snapshot.value.entries.length}) }}</h3>
      </div>
      <button
        v-if="pendingQueue.snapshot.value.paused"
        type="button"
        class="shrink-0 inline-flex items-center gap-1 rounded-lg px-2.5 py-1 text-xs font-medium transition-all duration-150 cursor-pointer disabled:opacity-40 disabled:cursor-not-allowed"
        :class="isDark
          ? 'bg-lx-surface-sunken text-lx-primary hover:bg-lx-surface'
          : 'bg-lx-surface text-lx-primary hover:bg-lx-surface-elevated'"
        :disabled="pendingQueue.changing.value"
        @click="pendingQueue.resume()"
      >{{ t('chat.pending.resume') }}</button>
    </div>
    <p
      v-if="pendingQueue.snapshot.value.failure || pendingQueue.error.value"
      class="mt-1.5 rounded-lg bg-lx-danger/10 px-2.5 py-1.5 text-xs text-lx-danger dark:text-lx-danger"
      role="alert"
    >
      {{ pendingQueue.error.value || pendingQueue.snapshot.value.failure }}
    </p>
    <TransitionGroup tag="ol" name="pending-item" class="mt-2 max-h-32 space-y-1 overflow-y-auto pr-0.5 scrollbar-thin">
      <li
        v-for="(entry, index) in pendingQueue.snapshot.value.entries"
        :key="entry.id"
        class="group/item flex items-center gap-2.5 rounded-xl px-2.5 py-1.5 text-xs transition-colors duration-150"
        :class="isDark
          ? 'bg-lx-surface hover:bg-lx-surface-hover text-lx-secondary'
          : 'bg-lx-surface-sunken/75 hover:bg-lx-surface-sunken text-lx-secondary'"
      >
        <span
          class="inline-flex h-4 min-w-4 shrink-0 items-center justify-center rounded-md px-1 text-lx-fs-2xs font-semibold tabular-nums select-none"
          :class="isDark ? 'bg-lx-surface-hover text-lx-tertiary' : 'bg-lx-surface-active/85 text-lx-tertiary'"
        >{{ index + 1 }}</span>
        <span v-if="entry.attachments.length" class="flex shrink-0 items-center gap-1">
          <img
            v-for="attachment in entry.attachments.slice(0, 2)"
            :key="attachment.id"
            :src="pendingQueue.attachmentUrl(entry.id, attachment.id)"
            :alt="attachment.name"
            :title="attachment.name"
            loading="lazy"
            decoding="async"
            data-testid="pending-attachment-thumb"
            class="h-6 w-6 shrink-0 rounded-md object-cover ring-1"
            :class="isDark ? 'ring-lx-border-subtle' : 'ring-lx-border'"
          />
          <span
            v-if="entry.attachments.length > 2"
            class="text-lx-fs-2xs font-semibold tabular-nums"
            :class="isDark ? 'text-lx-muted' : 'text-lx-faint'"
          >+{{ entry.attachments.length - 2 }}</span>
        </span>
        <span class="min-w-0 flex-1 truncate leading-5" :title="entry.input">{{ entry.input }}</span>
        <span
          v-if="entry.status === 'AWAITING_CONFIRM'"
          class="inline-flex shrink-0 items-center rounded-md px-2 py-0.5 text-lx-fs-sm font-medium"
          :class="isDark ? 'bg-lx-warning/15 text-lx-warning' : 'bg-lx-warning/10 text-lx-warning'"
        >{{ t('chat.pending.awaitingConfirm') }}</span>
        <span
          v-if="entry.dispatching"
          class="inline-flex shrink-0 items-center gap-1.5 rounded-md px-2 py-0.5 text-lx-fs-sm font-medium"
          :class="isDark ? 'bg-lx-success/15 text-lx-success' : 'bg-lx-success/10 text-lx-success'"
        >
          <span class="h-1.5 w-1.5 rounded-full bg-current lx-live-dot" aria-hidden="true" />
          {{ t('chat.pending.sending') }}
        </span>
        <div v-else class="flex shrink-0 items-center gap-1">
          <button
            v-if="entry.status !== 'PENDING'"
            type="button"
            data-testid="pending-confirm-btn"
            class="inline-flex items-center rounded-lg px-2 py-1 text-xs font-medium transition-all duration-150 cursor-pointer disabled:opacity-40 disabled:cursor-not-allowed"
            :class="isDark
              ? 'bg-lx-success/15 text-lx-success hover:bg-lx-success/25'
              : 'bg-lx-success/10 text-lx-success hover:bg-lx-success/20'"
            :disabled="pendingQueue.changing.value"
            :aria-label="t('chat.pending.confirmNamed', {input: entry.input})"
            @click="pendingQueue.confirm(entry.id)"
          >{{ t('chat.pending.confirm') }}</button>
          <button
            type="button"
            data-testid="pending-edit-btn"
            class="inline-flex h-6 w-6 items-center justify-center rounded-lg transition-all duration-150 cursor-pointer disabled:opacity-40 disabled:cursor-not-allowed"
            :class="isDark
              ? 'text-lx-muted hover:bg-lx-surface-hover hover:text-lx-primary-soft'
              : 'text-lx-muted hover:bg-lx-surface-active/75 hover:text-lx-primary-soft'"
            :title="t('chat.pending.edit')"
            :aria-label="t('chat.pending.editNamed', {input: entry.input})"
            :disabled="pendingQueue.changing.value"
            @click="emit('edit', entry)"
          >
            <svg class="h-3.5 w-3.5" viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
              <path d="M11.333 2.667a1.414 1.414 0 0 1 2 2L5.5 12.5l-2.833.833.833-2.833 7.833-7.833Z" />
            </svg>
          </button>
          <button
            type="button"
            data-testid="pending-cancel-btn"
            class="inline-flex items-center rounded-lg px-2 py-1 text-xs font-medium transition-all duration-150 cursor-pointer disabled:opacity-40 disabled:cursor-not-allowed"
            :class="isDark
              ? 'text-lx-muted hover:bg-lx-danger/15 hover:text-lx-danger-hover'
              : 'text-lx-faint hover:bg-lx-danger/10 hover:text-lx-danger-hover'"
            :aria-label="t('chat.pending.cancelNamed', {input: entry.input})"
            :disabled="pendingQueue.changing.value"
            @click="emit('restore', entry)"
          >{{ t('chat.pending.cancel') }}</button>
        </div>
      </li>
    </TransitionGroup>
  </section>
</template>

<style scoped>
.pending-item-enter-active,
.pending-item-leave-active {
  transition: opacity 180ms ease, transform 180ms cubic-bezier(0.22, 1, 0.36, 1);
}
.pending-item-move {
  transition: transform 200ms cubic-bezier(0.22, 1, 0.36, 1);
}
.pending-item-enter-from,
.pending-item-leave-to {
  opacity: 0;
  transform: translateY(-4px);
}
@media (prefers-reduced-motion: reduce) {
  .pending-item-enter-active,
  .pending-item-leave-active,
  .pending-item-move {
    transition: none;
  }
}
</style>
