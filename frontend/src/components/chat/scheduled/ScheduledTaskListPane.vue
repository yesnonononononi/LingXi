<script setup lang="ts">
/** 定时任务列表：一屏一块，只负责展示与选中，不碰请求。 */
import { t } from '../../../i18n';
import LxSkeleton from '../../common/LxSkeleton.vue';
import { displayStatusLabel, formatSchedule, permissionLabel } from '../../../utils/scheduledTaskFormat';
import type { ScheduledTaskVO } from '../../../types/scheduledTask';

defineProps<{
  tasks: ScheduledTaskVO[];
  loading: boolean;
  selectedTaskId: string | null;
}>();

const emit = defineEmits<{
  (e: 'select', taskId: string): void;
}>();
</script>

<template>
  <div class="col-span-5 overflow-y-auto pr-1 space-y-2 border-r border-lx-border-subtle">
    <LxSkeleton v-if="loading" variant="cards" :rows="3" compact :label="t('chat.scheduledTasks.loading')" />
    <div v-else-if="!tasks.length" class="text-xs text-lx-muted py-10 text-center">
      {{ t('chat.scheduledTasks.empty') }}
    </div>
    <template v-else>
      <div
        v-for="task in tasks"
        :key="task.id"
        :class="[
          'rounded-xl border p-3 cursor-pointer transition-colors text-xs',
          selectedTaskId === task.id
            ? 'border-lx-accent bg-lx-surface-active/60'
            : 'border-lx-border-subtle hover:bg-lx-surface-hover',
        ]"
        @click="emit('select', task.id)"
      >
        <div class="flex items-center justify-between gap-2">
          <span class="font-medium text-lx-primary truncate">
            {{ task.title || task.inputText }}
          </span>
          <span class="shrink-0 rounded px-1.5 py-0.5 text-[10px] bg-lx-surface-sunken text-lx-secondary">
            {{ displayStatusLabel(task) }}
          </span>
        </div>
        <div class="mt-1.5 flex items-center justify-between text-[11px] text-lx-tertiary">
          <span>{{ formatSchedule(task) }} · {{ permissionLabel(task.permissionMode) }}</span>
          <span>{{ task.successCount }}/{{ task.targetSuccessCount ?? '∞' }}</span>
        </div>
      </div>
    </template>
  </div>
</template>
