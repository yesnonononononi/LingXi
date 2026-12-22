<script setup lang="ts">
import { computed } from 'vue';
import LxNoticeCard from '../common/LxNoticeCard.vue';
import type { ScheduledTaskNoticeCard } from '../../utils/scheduledTaskNotifications';
import { STATUS_BG_SOFT, STATUS_FG } from '../../theme/mapping';
import { t } from '../../i18n';

const props = defineProps<{ card: ScheduledTaskNoticeCard }>();
const emit = defineEmits<{
  (e: 'dismiss', id: string): void;
  (e: 'openSession', sessionId: string): void;
}>();

type NoticeTone = keyof typeof STATUS_FG;

/** 阶段 → 语义色：色值一律查主题映射表，不在组件里另写一套 Tailwind 色号。 */
const TONE_BY_PHASE: Readonly<Record<string, NoticeTone>> = Object.freeze({
  SUCCEEDED: 'success',
  FAILED: 'danger',
  RETRY_SCHEDULED: 'warning',
});

const phaseLabel = computed(() => {
  switch (props.card.phase) {
    case 'STARTED':
      return t('chat.scheduledTasks.notice.started');
    case 'SUCCEEDED':
      return t('chat.scheduledTasks.notice.succeeded');
    case 'FAILED':
      return t('chat.scheduledTasks.notice.failed');
    case 'RETRY_SCHEDULED':
      return t('chat.scheduledTasks.notice.retryScheduled');
    case 'CANCELLED':
      return t('chat.scheduledTasks.notice.cancelled');
    default:
      // 未知阶段不冒充「失败」：误导用户去查一次根本不存在的故障，比留白更糟。
      return t('chat.scheduledTasks.notice.unknown');
  }
});

const badgeToneClass = computed(() => {
  const tone = TONE_BY_PHASE[props.card.phase] ?? 'info';
  return [STATUS_BG_SOFT[tone], STATUS_FG[tone]].join(' ');
});
</script>

<template>
  <LxNoticeCard
    :close-label="t('chat.scheduledTasks.notice.close')"
    data-testid="scheduled-task-notice-card"
    :data-phase="card.phase"
    @dismiss="emit('dismiss', card.id)"
  >
    <template #icon>
      <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
        <circle cx="12" cy="12" r="8.5" />
        <polyline points="12 7.5 12 12 15 13.8" />
      </svg>
    </template>

    <div class="scheduled-notice__title-row">
      <span class="scheduled-notice__title truncate">{{ card.taskTitle }}</span>
      <span :class="['shrink-0 rounded px-1.5 py-0.5 text-[10px] font-medium', badgeToneClass]">
        {{ phaseLabel }}
      </span>
    </div>
    <div v-if="card.summary" class="scheduled-notice__body">{{ card.summary }}</div>
    <button
      v-if="card.sessionId"
      type="button"
      class="mt-1 self-start text-[11px] font-medium text-lx-accent hover:underline cursor-pointer"
      @click.stop="emit('openSession', card.sessionId)"
    >
      {{ t('chat.scheduledTasks.notice.openAudit') }}
    </button>
  </LxNoticeCard>
</template>

<style scoped>
.scheduled-notice__title-row {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}

.scheduled-notice__title {
  font-size: var(--lx-font-size-sm);
  font-weight: 600;
  color: var(--lx-text-primary);
}

.scheduled-notice__body {
  font-size: var(--lx-font-size-sm);
  line-height: 1.45;
  color: var(--lx-text-secondary);
  overflow-wrap: anywhere;
  max-height: 120px;
  overflow-y: auto;
}
</style>
