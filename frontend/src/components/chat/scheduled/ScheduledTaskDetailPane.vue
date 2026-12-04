<script setup lang="ts">
/**
 * 定时任务详情：任务配置摘要 + 操作按钮 + 审计会话。
 *
 * 动作准入（能不能暂停/立即执行/改/删）在这里由 `task` 自身派生，宿主不必替它算：
 * 「运行中」由后端 VO 的 `running` 表达，与调度生命周期 `status` 可同时成立。
 */
import { computed } from 'vue';
import { t } from '../../../i18n';
import ScheduledTaskAuditList from './ScheduledTaskAuditList.vue';
import { ScheduledTaskAPI } from '../../../services/scheduledTask';
import { formatTaskTime, taskRunStatusLabel } from '../../../utils/scheduledTaskFormat';
import type { SessionVO } from '../../../types/chat';
import type { ScheduledTaskVO } from '../../../types/scheduledTask';

const props = defineProps<{
  task: ScheduledTaskVO;
  auditSessions: SessionVO[];
  loadingSessions: boolean;
}>();

const emit = defineEmits<{
  (e: 'togglePause', task: ScheduledTaskVO): void;
  (e: 'runNow', task: ScheduledTaskVO): void;
  (e: 'edit', task: ScheduledTaskVO): void;
  (e: 'remove', task: ScheduledTaskVO): void;
  (e: 'removeAttachment', task: ScheduledTaskVO, attachmentId: string): void;
  (e: 'openSession', sessionId: string): void;
  (e: 'removeSession', sessionId: string): void;
}>();

/** 运行中不许改配置也不许删（后端同样会拒）。 */
const canMutate = computed(() => !props.task.running);
const canPauseOrResume = computed(() => !props.task.running && props.task.status !== 'COMPLETED');
const canRunNow = computed(() => !props.task.running && props.task.status === 'ACTIVE');
</script>

<template>
  <div class="col-span-7 overflow-y-auto pl-1 flex flex-col gap-4 text-xs">
    <div class="rounded-xl border border-lx-border-subtle p-4 space-y-3 bg-lx-surface-elevated">
      <div class="flex items-start justify-between gap-3">
        <!--
          `flex-1`：本行是 `justify-between`，没有它这块按内容收缩，指令只占左边一小条，
          右边留出大片空白（滚动条也悬在中间）。填满除按钮组之外的剩余宽度。
        -->
        <div class="min-w-0 flex-1">
          <h3 class="text-sm font-semibold text-lx-primary truncate">
            {{ task.title || task.inputText }}
          </h3>
          <!--
            指令长度不受控：定时任务的 Prompt 常带整段流程与路径，不封顶时详情卡随指令一起长高，
            把下方的审计会话和整个 680px 弹窗一起撑爆。改成固定高度滚动框，只让指令自己滚。
            `overscroll-contain`：滚到底不要把滚动链交给外层弹窗，否则审计列表会跟着跳。
          -->
          <p class="text-[11px] text-lx-tertiary mt-1 max-h-60 overflow-y-auto overscroll-contain scrollbar-thin whitespace-pre-wrap break-words pr-1">{{ task.inputText }}</p>
        </div>
        <div class="flex shrink-0 items-center gap-1.5">
          <button
            v-if="canPauseOrResume"
            type="button"
            class="px-2 py-1 rounded border border-lx-border hover:bg-lx-surface-hover cursor-pointer"
            @click="emit('togglePause', task)"
          >
            {{ task.status === 'PAUSED' ? t('chat.scheduledTasks.resume') : t('chat.scheduledTasks.pause') }}
          </button>
          <button
            v-if="canRunNow"
            type="button"
            class="px-2 py-1 rounded border border-lx-border hover:bg-lx-surface-hover cursor-pointer"
            @click="emit('runNow', task)"
          >
            {{ t('chat.scheduledTasks.runNow') }}
          </button>
          <button
            v-if="canMutate"
            type="button"
            class="px-2 py-1 rounded border border-lx-border hover:bg-lx-surface-hover cursor-pointer"
            @click="emit('edit', task)"
          >
            {{ t('common.edit') }}
          </button>
          <button
            v-if="canMutate"
            type="button"
            class="px-2 py-1 rounded border border-lx-danger/40 text-lx-danger hover:bg-lx-danger/10 cursor-pointer"
            @click="emit('remove', task)"
          >
            {{ t('common.remove') }}
          </button>
        </div>
      </div>

      <div class="grid grid-cols-2 gap-2 text-[11px] text-lx-secondary pt-2 border-t border-lx-border-subtle">
        <div>{{ t('chat.scheduledTasks.nextRun') }}: {{ formatTaskTime(task.nextRunAt) }}</div>
        <div>{{ t('chat.scheduledTasks.lastFinished') }}: {{ formatTaskTime(task.lastFinishedAt) }}</div>
        <div>{{ t('chat.scheduledTasks.retries') }}: {{ task.consecutiveRetryCount }} / {{ task.maxConsecutiveRetries }}</div>
        <div>{{ t('chat.scheduledTasks.lastStatus') }}: {{ taskRunStatusLabel(task.lastRunStatus) }}</div>
      </div>

      <div v-if="task.lastError" class="text-[11px] text-lx-danger bg-lx-danger/10 rounded-lg px-2.5 py-1.5">
        {{ task.lastError }}
      </div>

      <div v-if="task.attachments?.length" class="flex flex-wrap gap-2 pt-1">
        <div
          v-for="att in task.attachments"
          :key="att.id"
          class="relative group rounded-lg overflow-hidden border border-lx-border w-14 h-14"
        >
          <img
            :src="ScheduledTaskAPI.attachmentUrl(task.id, att.id)"
            :alt="att.name"
            class="w-full h-full object-cover"
          />
          <button
            type="button"
            class="absolute top-0.5 right-0.5 w-4 h-4 rounded-full bg-lx-danger text-lx-on-accent text-[10px] leading-none hidden group-hover:flex items-center justify-center cursor-pointer"
            @click="emit('removeAttachment', task, att.id)"
          >
            ×
          </button>
        </div>
      </div>
    </div>

    <ScheduledTaskAuditList
      :sessions="auditSessions"
      :loading="loadingSessions"
      @open="emit('openSession', $event)"
      @remove="emit('removeSession', $event)"
    />
  </div>
</template>
