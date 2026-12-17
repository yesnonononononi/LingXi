<script setup lang="ts">
/**
 * 定时任务表单面板：新建与编辑共用一套字段，表单状态自持，保存编排交给宿主。
 *
 * 表单状态收在单个 `form` 对象里而不是十几个平铺 ref —— 平铺时「重置」「回填」「提交」
 * 三处都要逐个重列字段，漏一个就是脏值。
 */
import { computed, reactive, ref } from 'vue';
import LxSelect from '../../common/LxSelect.vue';
import { t } from '../../../i18n';
import type { AgentVO, ModelConfig, WorkspaceVO } from '../../../types/chat';
import type { ScheduledTaskCommand, ScheduledTaskPermissionMode, ScheduledTaskScheduleType, ScheduledTaskVO } from '../../../types/scheduledTask';
import type { SelectOption } from '../../../types/ui';
import { providerGroupedOptions } from '../../../utils/modelOptions';
import LxInput from '../../common/LxInput.vue';

const props = defineProps<{
  models: ModelConfig[];
  workspaces: WorkspaceVO[];
  agents: AgentVO[];
  saving: boolean;
  /** 待编辑的任务；为 null 即新建。面板只在挂载时读它，宿主靠 v-if 保证每次打开都是新实例。 */
  initialTask?: ScheduledTaskVO | null;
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
  /*
   * 数字输入框的 v-model 会自动套 .number：输入是 number，清空后是空串。
   * 所以这四格按 `number | ''` 如实建档 —— 曾把它们声明成 string，运行期拿到 number，
   * 提交时一句 `.trim()` 就炸在用户脸上。
   */
  /** 间隔以「秒」为唯一编辑单位：毫秒只能由整秒换算而来，往返无损。 */
  intervalSeconds: number | '';
  /** 调度类型：固定间隔或 cron，决定提交哪一组调度参数。 */
  scheduleType: ScheduledTaskScheduleType;
  /** 5 段 cron 表达式（分 时 日 月 周）；语法对错由后端权威判定。 */
  cronExpression: string;
  retryPercent: number | '';
  /** 留空 = 不限次数。 */
  targetSuccess: number | '';
  maxRetries: number | '';
  permission: ScheduledTaskPermissionMode;
  modelId: string;
  agentId: string;
  workspaceId: string;
  runImmediately: boolean;
};

/**
 * 新建态的初始值。
 *
 * <p>与 {@link formFromTask} 平级，各自完整描述一种初始值，而不是「先铺默认再打补丁」：
 * 后者漏写一个字段，就静默沿用上一次的脏值。</p>
 */
function defaultForm(): FormState {
  return {
    title: '',
    inputText: '',
    intervalSeconds: 600,
    scheduleType: 'FIXED_INTERVAL',
    cronExpression: '',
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

/**
 * 编辑态：把任务快照折成表单状态。
 *
 * <p>与 {@link defaultForm} 平级而不是「先重置再打补丁」：两条路径各自完整描述一种初始值，
 * 字段漏填在新建侧表现为空值、在编辑侧表现为回落默认，都会被肉眼看见；
 * 用 `Object.assign(form, defaultForm())` 再逐字段覆盖则会让漏填静默沿用上一次的脏值。</p>
 */
function formFromTask(task: ScheduledTaskVO): FormState {
  return {
    title: task.title ?? '',
    inputText: task.inputText,
    intervalSeconds: Math.round((task.intervalMs ?? 600_000) / 1000),
    scheduleType: task.scheduleType ?? 'FIXED_INTERVAL',
    cronExpression: task.cronExpression ?? '',
    retryPercent: task.retryIntervalPercent,
    targetSuccess: task.targetSuccessCount ?? '',
    maxRetries: task.maxConsecutiveRetries,
    permission: task.permissionMode,
    modelId: task.modelId ?? '',
    agentId: task.agentId ?? '',
    workspaceId: task.workspaceId ?? '',
    // 「保存后立即执行」是这次保存的动作开关，不是任务配置，编辑既有任务时永远从关闭开始。
    runImmediately: false,
  };
}

const form = reactive<FormState>(props.initialTask ? formFromTask(props.initialTask) : defaultForm());
const editingId = ref<string | null>(props.initialTask?.id ?? null);
const pendingFiles = ref<File[]>([]);

/*
 * 下拉选项全部用字符串值：LxSelect 的比较契约是按字符串，空串即「不绑定 / 用默认」，
 * 与表单里 modelId/agentId/workspaceId 的空串语义天然一致。
 */
/** 调度方式：两选项互斥，选中哪一方就只提交哪一方的参数。 */
const scheduleTypeOptions = computed<SelectOption<ScheduledTaskScheduleType>[]>(() => [
  { value: 'FIXED_INTERVAL', label: t('chat.scheduledTasks.scheduleType.fixedInterval') },
  { value: 'CRON', label: t('chat.scheduledTasks.scheduleType.cron') },
]);

const permissionOptions = computed<SelectOption<ScheduledTaskPermissionMode>[]>(() => [
  { value: 'READ_ONLY_REVIEW', label: t('chat.scheduledTasks.permissions.readOnly') },
  { value: 'DELEGATED_APPROVAL', label: t('chat.scheduledTasks.permissions.delegated') },
  { value: 'FULL_ACCESS', label: t('chat.scheduledTasks.permissions.fullAccess') },
]);

const workspaceOptions = computed<SelectOption<string>[]>(() => [
  { value: '', label: t('chat.scheduledTasks.fields.noneOption') },
  ...props.workspaces.map(ws => ({ value: String(ws.id), label: ws.name || ws.workDir || String(ws.id) })),
]);

const modelOptions = computed<SelectOption<string>[]>(() => [
  { value: '', label: t('chat.scheduledTasks.fields.defaultOption') },
  // 分组口径与聊天输入区一致：组名 = 提供商，选项只放模型名。
  ...providerGroupedOptions(props.models, model => String(model.id)),
]);

const agentOptions = computed<SelectOption<string>[]>(() => [
  { value: '', label: t('chat.scheduledTasks.fields.defaultOption') },
  ...props.agents.map(agent => ({ value: String(agent.id), label: agent.name })),
]);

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

/**
 * cron 的业务时区：由浏览器报它当前所在时区，后端只在留空时才回落到运行环境时区。
 * 落库后固定，之后改系统时区也不会让「每天 9 点」漂到别的时刻。
 */
function browserTimeZone(): string | null {
  return Intl.DateTimeFormat().resolvedOptions().timeZone || null;
}

function submit(): void {
  if (!form.inputText.trim()) {
    emit('invalid', t('chat.scheduledTasks.validation.inputRequired'));
    return;
  }
  // 前端只挡「空 / 非数字 / 非正数」与「cron 表达式为空」；间隔下限（10 秒）与 cron 语法
  // 都由后端权威校验 —— 两处各写一份必然漂移。
  const isCron = form.scheduleType === 'CRON';
  const intervalSeconds = Number(form.intervalSeconds);
  if (isCron) {
    if (!form.cronExpression.trim()) {
      emit('invalid', t('chat.scheduledTasks.validation.cronRequired'));
      return;
    }
  } else if (!Number.isFinite(intervalSeconds) || intervalSeconds <= 0) {
    emit('invalid', t('chat.scheduledTasks.validation.intervalInvalid'));
    return;
  }
  // 清空即「不限次数」；其余交给整数校验，不再从字符串 parse。
  const targetSuccessCount = form.targetSuccess === '' ? null : Number(form.targetSuccess);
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
    scheduleType: form.scheduleType,
    intervalMs: isCron ? null : Math.round(intervalSeconds * 1000),
    cronExpression: isCron ? form.cronExpression.trim() : null,
    timezone: isCron ? browserTimeZone() : null,
    retryIntervalPercent: Math.min(100, Math.max(1, Math.round(Number(form.retryPercent || 10)))),
    targetSuccessCount,
    maxConsecutiveRetries: Math.max(0, Math.round(Number(form.maxRetries || 0))),
    runImmediately: form.runImmediately,
  }, [...pendingFiles.value], editingId.value);
}

defineExpose({ markUploadRetry });
</script>

<template>
  <div class="mt-4 flex-1 overflow-y-auto pr-1 space-y-3 text-xs">
    <div class="grid grid-cols-2 gap-3">
      <label class="flex flex-col gap-1">
        <span class="text-lx-secondary">{{ t('chat.scheduledTasks.fields.title') }}</span>
        <LxInput
          v-model="form.title"
          type="text"
          class="w-full"
          :placeholder="t('chat.scheduledTasks.fields.titlePlaceholder')"
        />
      </label>
      <label class="flex flex-col gap-1">
        <span class="text-lx-secondary">{{ t('chat.scheduledTasks.fields.permission') }}</span>
        <LxSelect
          id="scheduled-task-permission"
          v-model="form.permission"
          data-testid="scheduled-permission-select"
          :label="t('chat.scheduledTasks.fields.permission')"
          :options="permissionOptions"
        />
      </label>
    </div>

    <label class="flex flex-col gap-1">
      <span class="text-lx-secondary">{{ t('chat.scheduledTasks.fields.inputText') }}</span>
      <LxInput
        v-model="form.inputText"
        multiline
        rows="4"
        class="w-full resize-y"
        :placeholder="t('chat.scheduledTasks.fields.inputPlaceholder')"
      />
    </label>

    <div class="grid grid-cols-2 gap-3">
      <label class="flex flex-col gap-1">
        <span class="text-lx-secondary">{{ t('chat.scheduledTasks.fields.scheduleType') }}</span>
        <LxSelect
          id="scheduled-task-schedule-type"
          v-model="form.scheduleType"
          data-testid="scheduled-schedule-type-select"
          :label="t('chat.scheduledTasks.fields.scheduleType')"
          :options="scheduleTypeOptions"
        />
      </label>
      <label v-if="form.scheduleType === 'CRON'" class="flex flex-col gap-1">
        <span class="text-lx-secondary">{{ t('chat.scheduledTasks.fields.cronExpression') }}</span>
        <LxInput
          v-model="form.cronExpression"
          type="text"
          class="w-full"
          :placeholder="t('chat.scheduledTasks.fields.cronPlaceholder')"
        />
      </label>
    </div>

    <div class="grid grid-cols-4 gap-3">
      <label v-if="form.scheduleType === 'FIXED_INTERVAL'" class="flex flex-col gap-1">
        <span class="text-lx-secondary">{{ t('chat.scheduledTasks.fields.intervalSeconds') }}</span>
        <LxInput
          v-model.number="form.intervalSeconds"
          type="number"
          min="10"
          step="1"
          class="w-full"
        />
      </label>
      <label class="flex flex-col gap-1">
        <span class="text-lx-secondary">{{ t('chat.scheduledTasks.fields.retryPercent') }}</span>
        <LxInput
          v-model.number="form.retryPercent"
          type="number"
          min="1"
          max="100"
          class="w-full"
        />
      </label>
      <label class="flex flex-col gap-1">
        <span class="text-lx-secondary">{{ t('chat.scheduledTasks.fields.maxRetries') }}</span>
        <LxInput
          v-model.number="form.maxRetries"
          type="number"
          min="0"
          class="w-full"
        />
      </label>
      <label class="flex flex-col gap-1">
        <span class="text-lx-secondary">{{ t('chat.scheduledTasks.fields.targetSuccess') }}</span>
        <LxInput
          v-model.number="form.targetSuccess"
          type="number"
          min="1"
          :placeholder="t('chat.scheduledTasks.fields.unlimited')"
          class="w-full"
        />
      </label>
    </div>

    <div class="grid grid-cols-3 gap-3">
      <label class="flex flex-col gap-1">
        <span class="text-lx-secondary">{{ t('chat.scheduledTasks.fields.workspace') }}</span>
        <LxSelect
          id="scheduled-task-workspace"
          v-model="form.workspaceId"
          data-testid="scheduled-workspace-select"
          :label="t('chat.scheduledTasks.fields.workspace')"
          :options="workspaceOptions"
        />
      </label>
      <label class="flex flex-col gap-1">
        <span class="text-lx-secondary">{{ t('chat.scheduledTasks.fields.model') }}</span>
        <LxSelect
          id="scheduled-task-model"
          v-model="form.modelId"
          data-testid="scheduled-model-select"
          searchable
          :label="t('chat.scheduledTasks.fields.model')"
          :options="modelOptions"
        />
      </label>
      <label class="flex flex-col gap-1">
        <span class="text-lx-secondary">{{ t('chat.scheduledTasks.fields.agent') }}</span>
        <LxSelect
          id="scheduled-task-agent"
          v-model="form.agentId"
          data-testid="scheduled-agent-select"
          :label="t('chat.scheduledTasks.fields.agent')"
          :options="agentOptions"
        />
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
