<script setup lang="ts">
/**
 * 定时任务表单面板：新建与编辑共用一套字段，表单状态自持，保存编排交给宿主。
 *
 * 表单状态收在单个 `form` 对象里而不是十几个平铺 ref —— 平铺时「重置」「回填」「提交」
 * 三处都要逐个重列字段，漏一个就是脏值。
 */
import { reactive, ref } from 'vue';
import { t } from '../../../i18n';
import type { AgentVO, ModelConfig, WorkspaceVO } from '../../../types/chat';
import type { ScheduledTaskCommand, ScheduledTaskPermissionMode, ScheduledTaskVO } from '../../../types/scheduledTask';

defineProps<{
  models: ModelConfig[];
  workspaces: WorkspaceVO[];
  agents: AgentVO[];
  saving: boolean;
}>();

const emit = defineEmits<{
  (e: 'submit', command: ScheduledTaskCommand, files: File[], editingId: string | null): void;
  (e: 'cancel'): void;
  /** 校验失败交给宿主统一展示：面板与宿主各挂一条错误条，用户会看到同一句话两遍。 */
  (e: 'invalid', message: string): void;
}>();

type FormState = {
  title: string;
  inputText: string;
  /** 间隔以「秒」为唯一编辑单位：毫秒只能由整秒换算而来，往返无损。 */
  intervalSeconds: number;
  retryPercent: number;
  targetSuccess: string;
  maxRetries: number;
  permission: ScheduledTaskPermissionMode;
  modelId: string;
  agentId: string;
  workspaceId: string;
  runImmediately: boolean;
};

function defaultForm(): FormState {
  return {
    title: '',
    inputText: '',
    intervalSeconds: 600,
    retryPercent: 10,
    targetSuccess: '',
    maxRetries: 0,
    permission: 'READ_ONLY_REVIEW',
    modelId: '',
    agentId: '',
    workspaceId: '',
    runImmediately: false,
  };
}

const form = reactive<FormState>(defaultForm());
const editingId = ref<string | null>(null);
const pendingFiles = ref<File[]>([]);

function openCreate(): void {
  editingId.value = null;
  Object.assign(form, defaultForm());
  pendingFiles.value = [];
}

function openEdit(task: ScheduledTaskVO): void {
  editingId.value = task.id;
  Object.assign(form, {
    title: task.title ?? '',
    inputText: task.inputText,
    intervalSeconds: Math.round(task.intervalMs / 1000),
    retryPercent: task.retryIntervalPercent,
    targetSuccess: task.targetSuccessCount == null ? '' : String(task.targetSuccessCount),
    maxRetries: task.maxConsecutiveRetries,
    permission: task.permissionMode,
    modelId: task.modelId ?? '',
    agentId: task.agentId ?? '',
    workspaceId: task.workspaceId ?? '',
    runImmediately: false,
  });
  pendingFiles.value = [];
}

/**
 * 附件部分上传失败后的收口：任务本身已入库，切到编辑态并把没传成功的文件留在待传列表，
 * 直接重试只会补传图片，不会再建一条重复任务。
 */
function markUploadRetry(savedTaskId: string, uploadedCount: number): void {
  editingId.value = savedTaskId;
  pendingFiles.value = pendingFiles.value.slice(uploadedCount);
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

function submit(): void {
  if (!form.inputText.trim()) {
    emit('invalid', t('chat.scheduledTasks.validation.inputRequired'));
    return;
  }
  // 下限（10 秒）由后端权威校验，前端不复刻该常量，避免两处口径打架。
  const intervalSeconds = Number(form.intervalSeconds);
  if (!Number.isFinite(intervalSeconds) || intervalSeconds <= 0) {
    emit('invalid', t('chat.scheduledTasks.validation.inputRequired'));
    return;
  }
  const targetRaw = form.targetSuccess.trim();
  const targetSuccessCount = targetRaw ? Number(targetRaw) : null;
  if (targetSuccessCount !== null && (!Number.isInteger(targetSuccessCount) || targetSuccessCount < 1)) {
    emit('invalid', t('chat.scheduledTasks.validation.targetInvalid'));
    return;
  }

  emit('submit', {
    title: form.title.trim() || null,
    inputText: form.inputText.trim(),
    modelId: form.modelId || null,
    agentId: form.agentId || null,
    workspaceId: form.workspaceId || null,
    permissionMode: form.permission,
    intervalMs: Math.round(intervalSeconds * 1000),
    retryIntervalPercent: Math.min(100, Math.max(1, Math.round(Number(form.retryPercent || 10)))),
    targetSuccessCount,
    maxConsecutiveRetries: Math.max(0, Math.round(Number(form.maxRetries || 0))),
    runImmediately: form.runImmediately,
  }, [...pendingFiles.value], editingId.value);
}

defineExpose({ openCreate, openEdit, markUploadRetry });
</script>

<template>
  <div class="mt-4 flex-1 overflow-y-auto pr-1 space-y-3 text-xs">
    <div class="grid grid-cols-2 gap-3">
      <label class="flex flex-col gap-1">
        <span class="text-lx-secondary">{{ t('chat.scheduledTasks.fields.title') }}</span>
        <input
          v-model="form.title"
          type="text"
          class="rounded-lg border border-lx-border bg-lx-surface-elevated px-3 py-1.5 text-lx-primary outline-none focus:border-lx-accent"
          :placeholder="t('chat.scheduledTasks.fields.titlePlaceholder')"
        />
      </label>
      <label class="flex flex-col gap-1">
        <span class="text-lx-secondary">{{ t('chat.scheduledTasks.fields.permission') }}</span>
        <select
          v-model="form.permission"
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
        v-model="form.inputText"
        rows="4"
        class="rounded-lg border border-lx-border bg-lx-surface-elevated px-3 py-2 text-lx-primary outline-none focus:border-lx-accent"
        :placeholder="t('chat.scheduledTasks.fields.inputPlaceholder')"
      />
    </label>

    <div class="grid grid-cols-4 gap-3">
      <label class="flex flex-col gap-1">
        <span class="text-lx-secondary">{{ t('chat.scheduledTasks.fields.intervalSeconds') }}</span>
        <input
          v-model.number="form.intervalSeconds"
          type="number"
          min="10"
          step="1"
          class="rounded-lg border border-lx-border bg-lx-surface-elevated px-3 py-1.5 text-lx-primary outline-none focus:border-lx-accent"
        />
      </label>
      <label class="flex flex-col gap-1">
        <span class="text-lx-secondary">{{ t('chat.scheduledTasks.fields.retryPercent') }}</span>
        <input
          v-model.number="form.retryPercent"
          type="number"
          min="1"
          max="100"
          class="rounded-lg border border-lx-border bg-lx-surface-elevated px-3 py-1.5 text-lx-primary outline-none focus:border-lx-accent"
        />
      </label>
      <label class="flex flex-col gap-1">
        <span class="text-lx-secondary">{{ t('chat.scheduledTasks.fields.maxRetries') }}</span>
        <input
          v-model.number="form.maxRetries"
          type="number"
          min="0"
          class="rounded-lg border border-lx-border bg-lx-surface-elevated px-3 py-1.5 text-lx-primary outline-none focus:border-lx-accent"
        />
      </label>
      <label class="flex flex-col gap-1">
        <span class="text-lx-secondary">{{ t('chat.scheduledTasks.fields.targetSuccess') }}</span>
        <input
          v-model="form.targetSuccess"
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
          v-model="form.workspaceId"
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
          v-model="form.modelId"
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
          v-model="form.agentId"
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
      <input v-model="form.runImmediately" type="checkbox" />
      <span>{{ t('chat.scheduledTasks.fields.runImmediately') }}</span>
    </label>

    <div class="flex justify-end gap-2 pt-3 border-t border-lx-border-subtle">
      <button
        type="button"
        class="px-3 py-1.5 rounded-lg border border-lx-border text-lx-secondary hover:bg-lx-surface-hover cursor-pointer"
        @click="emit('cancel')"
      >
        {{ t('common.cancel') }}
      </button>
      <button
        type="button"
        :disabled="saving"
        class="px-4 py-1.5 rounded-lg bg-lx-accent text-lx-on-accent font-medium hover:opacity-90 disabled:opacity-50 cursor-pointer"
        @click="submit"
      >
        {{ saving ? t('common.saving') : t('common.save') }}
      </button>
    </div>
  </div>
</template>
