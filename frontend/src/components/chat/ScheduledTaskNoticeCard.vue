<script setup lang="ts">
import {computed} from 'vue';
import type {ScheduledTaskNoticeCard} from '../../utils/scheduledTaskNotifications';
import {t} from '../../i18n';

const props = defineProps<{ card: ScheduledTaskNoticeCard }>();
const emit = defineEmits<{
  (e: 'dismiss', id: string): void;
  (e: 'openSession', sessionId: string): void;
}>();

const phaseLabel = computed(() => {
  switch (props.card.phase) {
    case 'STARTED':
      return t('chat.scheduledTasks.notice.started');
    case 'SUCCEEDED':
      return t('chat.scheduledTasks.notice.succeeded');
    case 'RETRY_SCHEDULED':
      return t('chat.scheduledTasks.notice.retryScheduled');
    case 'CANCELLED':
      return t('chat.scheduledTasks.notice.cancelled');
    default:
      return t('chat.scheduledTasks.notice.failed');
  }
});

const badgeToneClass = computed(() => {
  switch (props.card.phase) {
    case 'SUCCEEDED':
      return 'bg-lx-success/15 text-lx-success';
    case 'FAILED':
      return 'bg-lx-danger/15 text-lx-danger';
    case 'RETRY_SCHEDULED':
      return 'bg-lx-warning/15 text-lx-warning';
    default:
      return 'bg-lx-accent/15 text-lx-accent';
  }
});
</script>

<template>
  <div
    class="scheduled-notice-card"
    role="status"
    data-test="scheduled-task-notice-card"
    :data-phase="card.phase"
  >
    <span class="scheduled-notice-card__icon" aria-hidden="true">
      <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
        <circle cx="12" cy="12" r="8.5" />
        <polyline points="12 7.5 12 12 15 13.8" />
      </svg>
    </span>

    <div class="scheduled-notice-card__content">
      <div class="scheduled-notice-card__title-row">
        <span class="scheduled-notice-card__title truncate">{{ card.taskTitle }}</span>
        <span :class="['shrink-0 rounded px-1.5 py-0.5 text-[10px] font-medium', badgeToneClass]">
          {{ phaseLabel }}
        </span>
      </div>
      <div v-if="card.summary" class="scheduled-notice-card__body">{{ card.summary }}</div>
      <button
        v-if="card.sessionId"
        type="button"
        class="mt-1 self-start text-[11px] font-medium text-lx-accent hover:underline cursor-pointer"
        @click.stop="emit('openSession', card.sessionId)"
      >
        {{ t('chat.scheduledTasks.notice.openAudit') }}
      </button>
    </div>

    <button
      type="button"
      class="scheduled-notice-card__close"
      :aria-label="t('chat.contextFact.close')"
      :title="t('chat.contextFact.close')"
      @click.stop="emit('dismiss', card.id)"
    >
      <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" aria-hidden="true">
        <line x1="6.5" y1="6.5" x2="17.5" y2="17.5" />
        <line x1="17.5" y1="6.5" x2="6.5" y2="17.5" />
      </svg>
    </button>
  </div>
</template>

<style scoped>
.scheduled-notice-card {
  position: relative;
  display: flex;
  align-items: flex-start;
  gap: 10px;
  width: 286px;
  box-sizing: border-box;
  padding: 12px 12px 12px 13px;
  border-radius: var(--lx-radius-lg);
  border: 1px solid var(--lx-border-subtle);
  background: var(--lx-surface-elevated);
  box-shadow: var(--lx-shadow-2);
  animation: scheduled-notice-in 220ms cubic-bezier(0.22, 1, 0.36, 1);
}

.scheduled-notice-card__icon {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 24px;
  height: 24px;
  flex: 0 0 24px;
  border-radius: var(--lx-radius-full);
  background: var(--lx-accent);
  color: var(--lx-text-on-accent);
}

.scheduled-notice-card__icon svg {
  width: 14px;
  height: 14px;
}

.scheduled-notice-card__content {
  min-width: 0;
  flex: 1 1 auto;
  display: flex;
  flex-direction: column;
  gap: 3px;
  padding-right: 14px;
}

.scheduled-notice-card__title-row {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}

.scheduled-notice-card__title {
  font-size: var(--lx-font-size-sm);
  font-weight: 600;
  color: var(--lx-text-primary);
}

.scheduled-notice-card__body {
  font-size: var(--lx-font-size-sm);
  line-height: 1.45;
  color: var(--lx-text-secondary);
  overflow-wrap: anywhere;
}

.scheduled-notice-card__close {
  position: absolute;
  top: 8px;
  right: 8px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 18px;
  height: 18px;
  border: 0;
  border-radius: var(--lx-radius-sm);
  background: transparent;
  color: var(--lx-text-faint);
  cursor: pointer;
}

.scheduled-notice-card__close svg {
  width: 11px;
  height: 11px;
}

.scheduled-notice-card__close:hover {
  background: var(--lx-surface-hover);
  color: var(--lx-text-primary);
}

@keyframes scheduled-notice-in {
  from {
    opacity: 0;
    transform: translateY(8px);
  }
  to {
    opacity: 1;
    transform: translateY(0);
  }
}
</style>
