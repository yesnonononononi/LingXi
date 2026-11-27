<script setup lang="ts">
/** 定时任务审计会话列表：与任务列表长得很像，但数据源与动作（打开/删除会话）完全不同，故独立成件。 */
import { t } from '../../../i18n';
import LxSkeleton from '../../common/LxSkeleton.vue';
import { formatTaskTime, sessionStatusLabel } from '../../../utils/scheduledTaskFormat';
import type { SessionVO } from '../../../types/chat';

defineProps<{
  sessions: SessionVO[];
  loading: boolean;
}>();

const emit = defineEmits<{
  (e: 'open', sessionId: string): void;
  (e: 'remove', sessionId: string): void;
}>();
</script>

<template>
  <div class="space-y-2">
    <h4 class="text-xs font-medium text-lx-secondary">{{ t('chat.scheduledTasks.auditSessions') }}</h4>
    <LxSkeleton v-if="loading" variant="list" :rows="3" compact :label="t('chat.scheduledTasks.loading')" />
    <div v-else-if="!sessions.length" class="text-lx-muted py-4 text-center">
      {{ t('chat.scheduledTasks.noAuditSessions') }}
    </div>
    <div v-else class="space-y-1.5">
      <div
        v-for="session in sessions"
        :key="String(session.id)"
        class="flex items-center justify-between gap-3 rounded-lg border border-lx-border-subtle px-3 py-2 hover:bg-lx-surface-hover"
      >
        <button
          type="button"
          class="min-w-0 flex-1 text-left cursor-pointer"
          @click="emit('open', String(session.id))"
        >
          <div class="font-medium text-lx-primary truncate">{{ session.name || session.id }}</div>
          <div class="text-[11px] text-lx-tertiary mt-0.5">
            {{ formatTaskTime(session.createTime) }} · {{ sessionStatusLabel(session) }}
          </div>
        </button>
        <button
          type="button"
          class="shrink-0 px-2 py-1 rounded text-[11px] text-lx-danger hover:bg-lx-danger/10 cursor-pointer"
          @click="emit('remove', String(session.id))"
        >
          {{ t('common.remove') }}
        </button>
      </div>
    </div>
  </div>
</template>
