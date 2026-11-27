<script setup lang="ts">
import {computed, ref, watch} from 'vue';
import LxModal from '../common/LxModal.vue';
import {ScheduledTaskAPI} from '../../services/scheduledTask';
import {AgentAPI} from '../../services/agent';
import {useConfirm} from '../../composables/useConfirm';
import {useTheme} from '../../composables/useTheme';
import {isOk} from '../../utils/api';
import {t} from '../../i18n';
import type {AgentVO, ModelConfig, SessionVO, WorkspaceVO} from '../../types/chat';
import type {
  ScheduledTaskCommand,
  ScheduledTaskPermissionMode,
  ScheduledTaskVO,
} from '../../types/scheduledTask';

const props = defineProps<{
  isOpen: boolean;
  isDark?: boolean;
  models: ModelConfig[];
  workspaces: WorkspaceVO[];
  deleteSession: (sessionId: string) => Promise<void>;
}>();

const emit = defineEmits<{
  (e: 'close'): void;
  (e: 'openSession', sessionId: string): void;
}>();

const { isDark: themeIsDark } = useTheme();
const isDark = computed(() => props.isDark ?? themeIsDark.value);
const { confirm, notice } = useConfirm();

const tasks = ref<ScheduledTaskVO[]>([]);
const agents = ref<AgentVO[]>([]);
const loading = ref(false);
const saving = ref(false);
const errorMessage = ref('');

const selectedTaskId = ref<string | null>(null);
const auditSessions = ref<SessionVO[]>([]);
const loadingSessions = ref(false);

const editingId = ref<string | null>(null);
const formOpen = ref(false);
const pendingFiles = ref<File[]>([]);

const formTitle = ref('');
const formInputText = ref('');
const formIntervalSeconds = ref(600);
const formRetryPercent = ref(10);
const formTargetSuccess = ref<string>('');
const formMaxRetries = ref(0);
const formPermission = ref<ScheduledTaskPermissionMode>('READ_ONLY_REVIEW');
const formModelId = ref<string>('');
const formAgentId = ref<string>('');
const formWorkspaceId = ref<string>('');
const formRunImmediately = ref(false);

const selectedTask = computed(() => tasks.value.find(item => item.id === selectedTaskId.value) ?? null);

const panelClass = computed(() =>
  [
    'w-[960px] max-w-[calc(100vw-2rem)] h-[680px] max-h-[calc(100vh-2rem)] rounded-3xl p-6 shadow-2xl border flex flex-col overflow-hidden',
    isDark.value
      ? 'bg-lx-canvas border-lx-border-subtle text-lx-primary-soft shadow-lx-3 backdrop-blur-2xl'
      : 'bg-lx-surface border-lx-border text-lx-primary-soft',
  ].join(' '),
);

async function loadTasks(preserveSelection = true): Promise<void> {
  loading.value = true;
  errorMessage.value = '';
  try {
    const [tasksRes, agentsRes] = await Promise.all([
      ScheduledTaskAPI.list(),
      AgentAPI.list(1, 100),
    ]);
    if (isOk(tasksRes.code) && tasksRes.data) {
      tasks.value = tasksRes.data;
      if (!preserveSelection || !tasks.value.some(item => item.id === selectedTaskId.value)) {
        selectedTaskId.value = tasks.value[0]?.id ?? null;
      }
      if (selectedTaskId.value) {
        await loadAuditSessions(selectedTaskId.value);
      } else {
        auditSessions.value = [];
      }
    } else {
      errorMessage.value = tasksRes.errMsg || t('chat.scheduledTasks.loadFailed');
    }
    if (isOk(agentsRes.code) && agentsRes.data?.records) {
      agents.value = agentsRes.data.records;
    }
  } catch (err) {
    errorMessage.value = err instanceof Error ? err.message : t('chat.scheduledTasks.loadFailed');
  } finally {
    loading.value = false;
  }
}

async function loadAuditSessions(taskId: string): Promise<void> {
  loadingSessions.value = true;
  try {
    const res = await ScheduledTaskAPI.sessions(taskId);
    if (isOk(res.code) && res.data) {
      auditSessions.value = res.data;
    } else {
      auditSessions.value = [];
    }
  } finally {
    loadingSessions.value = false;
  }
}

watch(() => props.isOpen, (open) => {
  if (!open) return;
  formOpen.value = false;
  pendingFiles.value = [];
  void loadTasks();
});

watch(selectedTaskId, (id) => {
  if (!id || !props.isOpen) {
    auditSessions.value = [];
    return;
  }
  void loadAuditSessions(id);
});

function openCreateForm(): void {
  editingId.value = null;
  formTitle.value = '';
  formInputText.value = '';
  formIntervalSeconds.value = 600;
  formRetryPercent.value = 10;
  formTargetSuccess.value = '';
  formMaxRetries.value = 0;
  formPermission.value = 'READ_ONLY_REVIEW';
  formModelId.value = '';
  formAgentId.value = '';
  formWorkspaceId.value = '';
  formRunImmediately.value = false;
  pendingFiles.value = [];
  errorMessage.value = '';
  formOpen.value = true;
}

function openEditForm(task: ScheduledTaskVO): void {
  editingId.value = task.id;
  formTitle.value = task.title ?? '';
  formInputText.value = task.inputText;
  formIntervalSeconds.value = Math.round(task.intervalMs / 1000);
  formRetryPercent.value = task.retryIntervalPercent;
  formTargetSuccess.value = task.targetSuccessCount == null ? '' : String(task.targetSuccessCount);
  formMaxRetries.value = task.maxConsecutiveRetries;
  formPermission.value = task.permissionMode;
  formModelId.value = task.modelId ?? '';
  formAgentId.value = task.agentId ?? '';
  formWorkspaceId.value = task.workspaceId ?? '';
  formRunImmediately.value = false;
  pendingFiles.value = [];
  errorMessage.value = '';
  formOpen.value = true;
}

function onPickFiles(event: Event): void {
  const input = event.target as HTMLInputElement;
  if (!input.files) return;
  pendingFiles.value = [...pendingFiles.value, ...Array.from(input.files)];
  input.value = '';
}

function removePendingFile(index: number): void {
  pendingFiles.value.splice(index, 1);
}

async function saveForm(): Promise<void> {
  if (!formInputText.value.trim()) {
    errorMessage.value = t('chat.scheduledTasks.validation.inputRequired');
    return;
  }
  // 间隔以「秒」为唯一编辑单位：毫秒只能由整秒换算而来，往返无损。
  // 下限（10 秒）由后端权威校验，前端不复刻该常量，避免两处口径打架。
  const intervalSeconds = Number(formIntervalSeconds.value);
  if (!Number.isFinite(intervalSeconds) || intervalSeconds <= 0) {
    errorMessage.value = t('chat.scheduledTasks.validation.inputRequired');
    return;
  }
  const intervalMs = Math.round(intervalSeconds * 1000);
  const targetRaw = formTargetSuccess.value.trim();
  const targetSuccessCount = targetRaw ? Number(targetRaw) : null;
  if (targetSuccessCount !== null && (!Number.isInteger(targetSuccessCount) || targetSuccessCount < 1)) {
    errorMessage.value = t('chat.scheduledTasks.validation.targetInvalid');
    return;
  }

  const command: ScheduledTaskCommand = {
    title: formTitle.value.trim() || null,
    inputText: formInputText.value.trim(),
    modelId: formModelId.value || null,
    agentId: formAgentId.value || null,
    workspaceId: formWorkspaceId.value || null,
    permissionMode: formPermission.value,
    intervalMs,
    retryIntervalPercent: Math.min(100, Math.max(1, Math.round(Number(formRetryPercent.value || 10)))),
    targetSuccessCount,
    maxConsecutiveRetries: Math.max(0, Math.round(Number(formMaxRetries.value || 0))),
    runImmediately: formRunImmediately.value,
  };

  saving.value = true;
  errorMessage.value = '';
  try {
    const res = editingId.value
      ? await ScheduledTaskAPI.update(editingId.value, command)
      : await ScheduledTaskAPI.create(command);
    if (!isOk(res.code) || !res.data) {
      errorMessage.value = res.errMsg || t('chat.scheduledTasks.saveFailed');
      return;
    }
    let saved = res.data;
    for (let index = 0; index < pendingFiles.value.length; index += 1) {
      const uploadRes = await ScheduledTaskAPI.uploadAttachment(saved.id, pendingFiles.value[index]);
      if (!isOk(uploadRes.code) || !uploadRes.data) {
        // 任务本身已经写进库了：切到编辑态、把没传成功的文件留在待传列表里，
        // 直接重试只会补传图片，不会再建一条重复任务。
        editingId.value = saved.id;
        pendingFiles.value = pendingFiles.value.slice(index);
        selectedTaskId.value = saved.id;
        await loadTasks();
        errorMessage.value = uploadRes.errMsg || t('chat.scheduledTasks.uploadFailed');
        return;
      }
      saved = uploadRes.data;
    }
    selectedTaskId.value = saved.id;
    formOpen.value = false;
    pendingFiles.value = [];
    await loadTasks();
  } catch (err) {
    errorMessage.value = err instanceof Error ? err.message : t('chat.scheduledTasks.saveFailed');
  } finally {
    saving.value = false;
  }
}

async function handleTogglePause(task: ScheduledTaskVO): Promise<void> {
  const res = task.status === 'PAUSED'
    ? await ScheduledTaskAPI.resume(task.id, false)
    : await ScheduledTaskAPI.pause(task.id);
  if (!isOk(res.code)) {
    await notice(res.errMsg || t('chat.scheduledTasks.actionFailed'));
    return;
  }
  await loadTasks();
}

async function handleRunNow(task: ScheduledTaskVO): Promise<void> {
  const res = await ScheduledTaskAPI.resume(task.id, true);
  if (!isOk(res.code)) {
    await notice(res.errMsg || t('chat.scheduledTasks.actionFailed'));
    return;
  }
  await loadTasks();
}

async function handleDeleteTask(task: ScheduledTaskVO): Promise<void> {
  const ok = await confirm({
    title: t('chat.scheduledTasks.deleteTitle'),
    content: t('chat.scheduledTasks.deleteConfirm'),
  });
  if (!ok) return;
  const res = await ScheduledTaskAPI.delete(task.id);
  if (!isOk(res.code)) {
    await notice(res.errMsg || t('chat.scheduledTasks.actionFailed'));
    return;
  }
  await loadTasks(false);
}

async function handleDeleteAttachment(task: ScheduledTaskVO, attachmentId: string): Promise<void> {
  const res = await ScheduledTaskAPI.deleteAttachment(task.id, attachmentId);
  if (!isOk(res.code)) {
    await notice(res.errMsg || t('chat.scheduledTasks.actionFailed'));
    return;
  }
  await loadTasks();
}

async function handleDeleteAuditSession(sessionId: string): Promise<void> {
  await props.deleteSession(sessionId);
  if (selectedTaskId.value) {
    await loadAuditSessions(selectedTaskId.value);
  }
}

function handleOpenAuditSession(sessionId: string): void {
  emit('openSession', sessionId);
  emit('close');
}

/** 任务调度状态；值域即后端 {@code ScheduledTaskStatus}。 */
function statusLabel(status: string): string {
  switch (status) {
    case 'ACTIVE':
      return t('chat.scheduledTasks.status.active');
    case 'RUNNING':
      return t('chat.scheduledTasks.status.running');
    case 'PAUSED':
      return t('chat.scheduledTasks.status.paused');
    case 'COMPLETED':
      return t('chat.scheduledTasks.status.completed');
    default:
      return status;
  }
}

/** 任务上次运行结果；值域即后端 {@code ScheduledTaskRunStatus}，从未运行是 null。 */
function taskRunStatusLabel(status: string | null | undefined): string {
  switch (status) {
    case 'SUCCEEDED':
      return t('chat.scheduledTasks.taskRunStatus.succeeded');
    case 'FAILED':
      return t('chat.scheduledTasks.taskRunStatus.failed');
    case 'CANCELLED':
      return t('chat.scheduledTasks.taskRunStatus.cancelled');
    default:
      return t('chat.scheduledTasks.taskRunStatus.none');
  }
}

/**
 * 审计会话的状态组合：后端 {@code SessionVO} 已给出「当前运行态」与「最近终结结果」两列，
 * 优先显示结果（用户更关心跑成没跑成），回落到运行态。
 * 这套词表（COMPLETED / IDLE / SUSPENDED…）与任务侧的 SUCCEEDED 不是同一套，不能复用上面的映射。
 */
function sessionStatusLabel(session: SessionVO): string {
  switch (session.lastOutcome) {
    case 'COMPLETED':
      return t('chat.scheduledTasks.sessionStatus.completed');
    case 'FAILED':
      return t('chat.scheduledTasks.sessionStatus.failed');
    case 'CANCELLED':
      return t('chat.scheduledTasks.sessionStatus.cancelled');
    default:
      break;
  }
  switch (session.runStatus) {
    case 'RUNNING':
      return t('chat.scheduledTasks.sessionStatus.running');
    case 'SUSPENDED':
      return t('chat.scheduledTasks.sessionStatus.suspended');
    default:
      return t('chat.scheduledTasks.sessionStatus.idle');
  }
}

/** 间隔展示：整分钟按分钟，其余按秒 —— 90 秒不能被显示成「2m」。 */
function formatInterval(intervalMs: number): string {
  const seconds = Math.round(intervalMs / 1000);
  if (seconds >= 60 && seconds % 60 === 0) {
    return `${seconds / 60}${t('chat.scheduledTasks.units.minute')}`;
  }
  return `${seconds}${t('chat.scheduledTasks.units.second')}`;
}

function formatTime(raw?: string | null): string {
  if (!raw) return '—';
  const date = new Date(raw);
  if (Number.isNaN(date.getTime())) return '—';
  return date.toLocaleString();
}

function permissionLabel(mode: ScheduledTaskPermissionMode): string {
  switch (mode) {
    case 'DELEGATED_APPROVAL':
      return t('chat.scheduledTasks.permissions.delegated');
    case 'FULL_ACCESS':
      return t('chat.scheduledTasks.permissions.fullAccess');
    default:
      return t('chat.scheduledTasks.permissions.readOnly');
  }
}
</script>

<template>
  <LxModal
    :open="isOpen"
    :close-on-backdrop="!formOpen"
    :close-on-esc="!formOpen"
    :aria-label="t('chat.scheduledTasks.title')"
    overlay-class="z-50 bg-black/50 backdrop-blur-sm"
    :panel-class="panelClass"
    @close="emit('close')"
  >
    <div class="flex items-center justify-between gap-4 pb-4 border-b border-lx-border-subtle">
      <div>
        <h2 class="text-base font-semibold text-lx-primary">{{ t('chat.scheduledTasks.title') }}</h2>
        <p class="text-xs text-lx-tertiary mt-0.5">{{ t('chat.scheduledTasks.subtitle') }}</p>
      </div>
      <div class="flex items-center gap-2">
        <button
          type="button"
          class="px-3 py-1.5 rounded-lg text-xs font-medium bg-lx-accent text-lx-on-accent hover:opacity-90 cursor-pointer"
          @click="openCreateForm"
        >
          {{ t('chat.scheduledTasks.create') }}
        </button>
        <button
          type="button"
          class="px-2.5 py-1.5 rounded-lg text-xs text-lx-tertiary hover:text-lx-primary hover:bg-lx-surface-hover cursor-pointer"
          @click="emit('close')"
        >
          {{ t('common.close') }}
        </button>
      </div>
    </div>

    <div v-if="errorMessage" class="mt-3 rounded-xl border border-lx-danger/40 bg-lx-danger/10 px-3 py-2 text-xs text-lx-danger">
      {{ errorMessage }}
    </div>

    <div v-if="formOpen" class="mt-4 flex-1 overflow-y-auto pr-1 space-y-3 text-xs">
      <div class="grid grid-cols-2 gap-3">
        <label class="flex flex-col gap-1">
          <span class="text-lx-secondary">{{ t('chat.scheduledTasks.fields.title') }}</span>
          <input
            v-model="formTitle"
            type="text"
            class="rounded-lg border border-lx-border bg-lx-surface-elevated px-3 py-1.5 text-lx-primary outline-none focus:border-lx-accent"
            :placeholder="t('chat.scheduledTasks.fields.titlePlaceholder')"
          />
        </label>
        <label class="flex flex-col gap-1">
          <span class="text-lx-secondary">{{ t('chat.scheduledTasks.fields.permission') }}</span>
          <select
            v-model="formPermission"
            class="rounded-lg border border-lx-border bg-lx-surface-elevated px-3 py-1.5 text-lx-primary outline-none focus:border-lx-accent"
          >
            <option value="READ_ONLY_REVIEW">{{ t('chat.scheduledTasks.permissions.readOnly') }}</option>
            <option value="DELEGATED_APPROVAL">{{ t('chat.scheduledTasks.permissions.delegated') }}</option>
            <option value="FULL_ACCESS">{{ t('chat.scheduledTasks.permissions.fullAccess') }}</option>
          </select>
        </label>
      </div>

      <label class="flex flex-col gap-1">
        <span class="text-lx-secondary">{{ t('chat.scheduledTasks.fields.inputText') }}</span>
        <textarea
          v-model="formInputText"
          rows="4"
          class="rounded-lg border border-lx-border bg-lx-surface-elevated px-3 py-2 text-lx-primary outline-none focus:border-lx-accent"
          :placeholder="t('chat.scheduledTasks.fields.inputPlaceholder')"
        />
      </label>

      <div class="grid grid-cols-4 gap-3">
        <label class="flex flex-col gap-1">
          <span class="text-lx-secondary">{{ t('chat.scheduledTasks.fields.intervalSeconds') }}</span>
          <input
            v-model.number="formIntervalSeconds"
            type="number"
            min="10"
            step="1"
            class="rounded-lg border border-lx-border bg-lx-surface-elevated px-3 py-1.5 text-lx-primary outline-none focus:border-lx-accent"
          />
        </label>
        <label class="flex flex-col gap-1">
          <span class="text-lx-secondary">{{ t('chat.scheduledTasks.fields.retryPercent') }}</span>
          <input
            v-model.number="formRetryPercent"
            type="number"
            min="1"
            max="100"
            class="rounded-lg border border-lx-border bg-lx-surface-elevated px-3 py-1.5 text-lx-primary outline-none focus:border-lx-accent"
          />
        </label>
        <label class="flex flex-col gap-1">
          <span class="text-lx-secondary">{{ t('chat.scheduledTasks.fields.maxRetries') }}</span>
          <input
            v-model.number="formMaxRetries"
            type="number"
            min="0"
            class="rounded-lg border border-lx-border bg-lx-surface-elevated px-3 py-1.5 text-lx-primary outline-none focus:border-lx-accent"
          />
        </label>
        <label class="flex flex-col gap-1">
          <span class="text-lx-secondary">{{ t('chat.scheduledTasks.fields.targetSuccess') }}</span>
          <input
            v-model="formTargetSuccess"
            type="number"
            min="1"
            :placeholder="t('chat.scheduledTasks.fields.unlimited')"
            class="rounded-lg border border-lx-border bg-lx-surface-elevated px-3 py-1.5 text-lx-primary outline-none focus:border-lx-accent"
          />
        </label>
      </div>

      <div class="grid grid-cols-3 gap-3">
        <label class="flex flex-col gap-1">
          <span class="text-lx-secondary">{{ t('chat.scheduledTasks.fields.workspace') }}</span>
          <select
            v-model="formWorkspaceId"
            class="rounded-lg border border-lx-border bg-lx-surface-elevated px-3 py-1.5 text-lx-primary outline-none focus:border-lx-accent"
          >
            <option value="">{{ t('chat.scheduledTasks.fields.noneOption') }}</option>
            <option v-for="ws in workspaces" :key="String(ws.id)" :value="String(ws.id)">
              {{ ws.name || ws.workDir }}
            </option>
          </select>
        </label>
        <label class="flex flex-col gap-1">
          <span class="text-lx-secondary">{{ t('chat.scheduledTasks.fields.model') }}</span>
          <select
            v-model="formModelId"
            class="rounded-lg border border-lx-border bg-lx-surface-elevated px-3 py-1.5 text-lx-primary outline-none focus:border-lx-accent"
          >
            <option value="">{{ t('chat.scheduledTasks.fields.defaultOption') }}</option>
            <option v-for="m in models" :key="String(m.id)" :value="String(m.id)">
              {{ m.name }}
            </option>
          </select>
        </label>
        <label class="flex flex-col gap-1">
          <span class="text-lx-secondary">{{ t('chat.scheduledTasks.fields.agent') }}</span>
          <select
            v-model="formAgentId"
            class="rounded-lg border border-lx-border bg-lx-surface-elevated px-3 py-1.5 text-lx-primary outline-none focus:border-lx-accent"
          >
            <option value="">{{ t('chat.scheduledTasks.fields.defaultOption') }}</option>
            <option v-for="a in agents" :key="String(a.id)" :value="String(a.id)">
              {{ a.name }}
            </option>
          </select>
        </label>
      </div>

      <div class="flex flex-col gap-2">
        <div class="flex items-center justify-between">
          <span class="text-lx-secondary">{{ t('chat.scheduledTasks.fields.attachments') }}</span>
          <label class="px-2.5 py-1 rounded-lg border border-lx-border hover:bg-lx-surface-hover cursor-pointer">
            {{ t('chat.scheduledTasks.fields.addImages') }}
            <input type="file" accept="image/png,image/jpeg,image/webp,image/gif" multiple class="hidden" @change="onPickFiles" />
          </label>
        </div>
        <div v-if="pendingFiles.length" class="flex flex-wrap gap-2">
          <span
            v-for="(file, idx) in pendingFiles"
            :key="`${file.name}-${idx}`"
            class="inline-flex items-center gap-1.5 rounded-lg border border-lx-border px-2 py-1 text-lx-secondary"
          >
            <span>{{ file.name }}</span>
            <button type="button" class="text-lx-danger cursor-pointer" @click="removePendingFile(idx)">×</button>
          </span>
        </div>
      </div>

      <label class="inline-flex items-center gap-2 text-lx-secondary cursor-pointer">
        <input v-model="formRunImmediately" type="checkbox" />
        <span>{{ t('chat.scheduledTasks.fields.runImmediately') }}</span>
      </label>

      <div class="flex justify-end gap-2 pt-3 border-t border-lx-border-subtle">
        <button
          type="button"
          class="px-3 py-1.5 rounded-lg border border-lx-border text-lx-secondary hover:bg-lx-surface-hover cursor-pointer"
          @click="formOpen = false"
        >
          {{ t('common.cancel') }}
        </button>
        <button
          type="button"
          :disabled="saving"
          class="px-4 py-1.5 rounded-lg bg-lx-accent text-lx-on-accent font-medium hover:opacity-90 disabled:opacity-50 cursor-pointer"
          @click="saveForm"
        >
          {{ saving ? t('common.saving') : t('common.save') }}
        </button>
      </div>
    </div>

    <div v-else class="mt-4 flex-1 min-h-0 grid grid-cols-12 gap-4">
      <!-- 左侧任务列表 -->
      <div class="col-span-5 overflow-y-auto pr-1 space-y-2 border-r border-lx-border-subtle">
        <div v-if="loading" class="text-xs text-lx-muted py-6 text-center">{{ t('chat.scheduledTasks.loading') }}</div>
        <div v-else-if="!tasks.length" class="text-xs text-lx-muted py-10 text-center">
          {{ t('chat.scheduledTasks.empty') }}
        </div>
        <div
          v-for="task in tasks"
          :key="task.id"
          :class="[
            'rounded-xl border p-3 cursor-pointer transition-colors text-xs',
            selectedTaskId === task.id
              ? 'border-lx-accent bg-lx-surface-active/60'
              : 'border-lx-border-subtle hover:bg-lx-surface-hover',
          ]"
          @click="selectedTaskId = task.id"
        >
          <div class="flex items-center justify-between gap-2">
            <span class="font-medium text-lx-primary truncate">
              {{ task.title || task.inputText }}
            </span>
            <span class="shrink-0 rounded px-1.5 py-0.5 text-[10px] bg-lx-surface-sunken text-lx-secondary">
              {{ statusLabel(task.status) }}
            </span>
          </div>
          <div class="mt-1.5 flex items-center justify-between text-[11px] text-lx-tertiary">
            <span>{{ formatInterval(task.intervalMs) }} · {{ permissionLabel(task.permissionMode) }}</span>
            <span>{{ task.successCount }}/{{ task.targetSuccessCount ?? '∞' }}</span>
          </div>
        </div>
      </div>

      <!-- 右侧任务详情与审计会话 -->
      <div class="col-span-7 overflow-y-auto pl-1 flex flex-col gap-4 text-xs">
        <template v-if="selectedTask">
          <div class="rounded-xl border border-lx-border-subtle p-4 space-y-3 bg-lx-surface-elevated">
            <div class="flex items-start justify-between gap-3">
              <div class="min-w-0">
                <h3 class="text-sm font-semibold text-lx-primary truncate">
                  {{ selectedTask.title || selectedTask.inputText }}
                </h3>
                <p class="text-[11px] text-lx-tertiary mt-1 whitespace-pre-wrap break-words">{{ selectedTask.inputText }}</p>
              </div>
              <div class="flex shrink-0 items-center gap-1.5">
                <button
                  v-if="selectedTask.status !== 'RUNNING' && selectedTask.status !== 'COMPLETED'"
                  type="button"
                  class="px-2 py-1 rounded border border-lx-border hover:bg-lx-surface-hover cursor-pointer"
                  @click="handleTogglePause(selectedTask)"
                >
                  {{ selectedTask.status === 'PAUSED' ? t('chat.scheduledTasks.resume') : t('chat.scheduledTasks.pause') }}
                </button>
                <button
                  v-if="selectedTask.status === 'ACTIVE'"
                  type="button"
                  class="px-2 py-1 rounded border border-lx-border hover:bg-lx-surface-hover cursor-pointer"
                  @click="handleRunNow(selectedTask)"
                >
                  {{ t('chat.scheduledTasks.runNow') }}
                </button>
                <button
                  v-if="selectedTask.status !== 'RUNNING'"
                  type="button"
                  class="px-2 py-1 rounded border border-lx-border hover:bg-lx-surface-hover cursor-pointer"
                  @click="openEditForm(selectedTask)"
                >
                  {{ t('common.edit') }}
                </button>
                <button
                  v-if="selectedTask.status !== 'RUNNING'"
                  type="button"
                  class="px-2 py-1 rounded border border-lx-danger/40 text-lx-danger hover:bg-lx-danger/10 cursor-pointer"
                  @click="handleDeleteTask(selectedTask)"
                >
                  {{ t('common.remove') }}
                </button>
              </div>
            </div>

            <div class="grid grid-cols-2 gap-2 text-[11px] text-lx-secondary pt-2 border-t border-lx-border-subtle">
              <div>{{ t('chat.scheduledTasks.nextRun') }}: {{ formatTime(selectedTask.nextRunAt) }}</div>
              <div>{{ t('chat.scheduledTasks.lastFinished') }}: {{ formatTime(selectedTask.lastFinishedAt) }}</div>
              <div>{{ t('chat.scheduledTasks.retries') }}: {{ selectedTask.consecutiveRetryCount }} / {{ selectedTask.maxConsecutiveRetries }}</div>
              <div>{{ t('chat.scheduledTasks.lastStatus') }}: {{ taskRunStatusLabel(selectedTask.lastRunStatus) }}</div>
            </div>

            <div v-if="selectedTask.lastError" class="text-[11px] text-lx-danger bg-lx-danger/10 rounded-lg px-2.5 py-1.5">
              {{ selectedTask.lastError }}
            </div>

            <div v-if="selectedTask.attachments?.length" class="flex flex-wrap gap-2 pt-1">
              <div
                v-for="att in selectedTask.attachments"
                :key="att.id"
                class="relative group rounded-lg overflow-hidden border border-lx-border w-14 h-14"
              >
                <img
                  :src="ScheduledTaskAPI.attachmentUrl(selectedTask.id, att.id)"
                  :alt="att.name"
                  class="w-full h-full object-cover"
                />
                <button
                  type="button"
                  class="absolute top-0.5 right-0.5 w-4 h-4 rounded-full bg-lx-danger text-lx-on-accent text-[10px] leading-none hidden group-hover:flex items-center justify-center cursor-pointer"
                  @click="handleDeleteAttachment(selectedTask, att.id)"
                >
                  ×
                </button>
              </div>
            </div>
          </div>

          <div class="space-y-2">
            <h4 class="text-xs font-medium text-lx-secondary">{{ t('chat.scheduledTasks.auditSessions') }}</h4>
            <div v-if="loadingSessions" class="text-lx-muted py-4 text-center">{{ t('chat.scheduledTasks.loading') }}</div>
            <div v-else-if="!auditSessions.length" class="text-lx-muted py-4 text-center">
              {{ t('chat.scheduledTasks.noAuditSessions') }}
            </div>
            <div v-else class="space-y-1.5">
              <div
                v-for="session in auditSessions"
                :key="String(session.id)"
                class="flex items-center justify-between gap-3 rounded-lg border border-lx-border-subtle px-3 py-2 hover:bg-lx-surface-hover"
              >
                <button
                  type="button"
                  class="min-w-0 flex-1 text-left cursor-pointer"
                  @click="handleOpenAuditSession(String(session.id))"
                >
                  <div class="font-medium text-lx-primary truncate">{{ session.name || session.id }}</div>
                  <div class="text-[11px] text-lx-tertiary mt-0.5">
                    {{ formatTime(session.createTime ? String(session.createTime) : null) }} · {{ sessionStatusLabel(session) }}
                  </div>
                </button>
                <button
                  type="button"
                  class="shrink-0 px-2 py-1 rounded text-[11px] text-lx-danger hover:bg-lx-danger/10 cursor-pointer"
                  @click="handleDeleteAuditSession(String(session.id))"
                >
                  {{ t('common.remove') }}
                </button>
              </div>
            </div>
          </div>
        </template>
      </div>
    </div>
  </LxModal>
</template>
