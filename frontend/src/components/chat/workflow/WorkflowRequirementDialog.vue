<script setup lang="ts">
/**
 * 运行需求弹窗：点「运行」时填写本次要达成的目标，提交后随运行冻结。
 *
 * <p>需求只在启动前编辑：提交即发出运行请求并切进运行视图，之后这份文本只作只读展示，
 * 界面不再给修改入口 —— 一个跑起来的目标不能被中途改掉，否则节点的产出与验收标准对不上。</p>
 *
 * <p>表单统一单列纵向排布，不用网格分栏：分栏会把同行的输入框挤进同一行高里。
 * 附件按行添加（对齐设置页的 MCP 请求头写法），不指望用户自己拼分隔符。</p>
 */
import {computed, reactive, ref, watch} from 'vue';
import LxInput from '../../common/LxInput.vue';
import LxModal from '../../common/LxModal.vue';
import {t} from '../../../i18n';
import type {WorkflowRequirementDraft} from '../../../composables/workflow/workflowRequirementDraft';

const props = withDefaults(defineProps<{
  open: boolean;
  /** 弹窗打开时带出的草稿（上次提交的那份或空表） */
  draft: WorkflowRequirementDraft;
  /** 触发中：按钮锁住，避免连点发出两条运行 */
  busy?: boolean;
}>(), {
  busy: false,
});

const emit = defineEmits<{
  /** 用户确认提交：内容已去掉空白，可直接作为启动请求 */
  (e: 'submit', draft: WorkflowRequirementDraft): void;
  /** 用户取消或关闭弹窗 */
  (e: 'close'): void;
}>();

const form = reactive({goal: '', scope: '', deliverables: '', constraints: ''});

/** 附件行：带稳定 id 做 v-for 的 key，删行/插行时输入框不会重新挂载。 */
interface AttachmentRow {
  id: number;
  path: string;
}

const attachments = ref<AttachmentRow[]>([]);
let nextAttachmentId = 0;

watch(() => props.open, open => {
  if (!open) return;
  form.goal = props.draft.goal;
  form.scope = props.draft.scope;
  form.deliverables = props.draft.deliverables;
  form.constraints = props.draft.constraints;
  attachments.value = props.draft.attachments.map(path => ({id: nextAttachmentId++, path}));
});

/** 需求描述必填：后端同样会拒空白目标，这里只让按钮保持不可提交。 */
const canSubmit = computed<boolean>(() => form.goal.trim().length > 0 && !props.busy);

const addAttachment = (): void => {
  attachments.value.push({id: nextAttachmentId++, path: ''});
};

const removeAttachment = (index: number): void => {
  attachments.value.splice(index, 1);
};

const submit = (): void => {
  if (!canSubmit.value) return;
  emit('submit', {
    goal: form.goal.trim(),
    scope: form.scope.trim(),
    deliverables: form.deliverables.trim(),
    constraints: form.constraints.trim(),
    attachments: attachments.value.map(row => row.path.trim()).filter(path => path.length > 0),
  });
};

const panelClass = 'w-full max-w-[520px] max-h-[90vh] overflow-y-auto bg-lx-surface dark:bg-lx-panel-surface rounded-2xl shadow-lx-2 border border-lx-border-faint dark:border-lx-border-subtle p-5 flex flex-col gap-4 transform transition-all duration-200';
const primaryBtn = 'px-4 py-1.5 text-xs sm:text-sm font-medium rounded-xl bg-lx-accent hover:bg-lx-accent-hover active:bg-lx-accent text-lx-on-accent transition-colors focus:outline-none cursor-pointer disabled:opacity-50 disabled:cursor-not-allowed';
const secondaryBtn = 'px-3.5 py-1.5 text-xs sm:text-sm font-medium text-lx-tertiary hover:text-lx-primary dark:hover:text-lx-primary bg-lx-surface-sunken hover:bg-lx-surface-active/80 dark:bg-lx-surface-hover dark:hover:bg-lx-surface-hover rounded-xl border border-lx-border/80 dark:border-lx-border-subtle transition-colors focus:outline-none cursor-pointer disabled:opacity-50 disabled:cursor-not-allowed';
const iconBtn = 'p-2 rounded-xl border transition cursor-pointer shrink-0 border-lx-border text-lx-muted hover:text-lx-danger-hover hover:border-lx-danger-border hover:bg-lx-danger-soft';
const addBtn = 'inline-flex items-center gap-1 px-2.5 py-1 rounded-lg border text-lx-fs-sm font-medium transition cursor-pointer shrink-0 border-lx-border text-lx-secondary hover:bg-lx-surface-hover';
const fieldLabel = 'text-xs font-medium text-lx-secondary';
</script>

<template>
  <LxModal
    :open="open"
    :close-on-backdrop="!busy"
    :close-on-esc="!busy"
    overlay-class="z-[99999] bg-lx-surface-hover backdrop-blur-sm transition-all duration-200"
    :panel-class="panelClass"
    :aria-label="t('filePreview.workflowRequirementTitle')"
    transition-name="lx-modal"
    @close="emit('close')"
  >
    <div class="flex items-start justify-between gap-3">
      <h3 class="text-base font-semibold text-lx-primary dark:text-lx-primary-soft">
        {{ t('filePreview.workflowRequirementTitle') }}
      </h3>
      <button
        type="button"
        class="p-1 rounded-md text-lx-muted transition-colors hover:text-lx-secondary cursor-pointer"
        :aria-label="t('common.close')"
        :disabled="busy"
        @click="emit('close')"
      >
        <svg class="w-4 h-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M18 6 6 18M6 6l12 12" /></svg>
      </button>
    </div>

    <p class="text-xs text-lx-muted leading-relaxed">{{ t('filePreview.workflowRequirementHint') }}</p>

    <div class="flex flex-col gap-4">
      <label class="block">
        <span :class="fieldLabel">{{ t('filePreview.workflowRequirementGoal') }}</span>
        <LxInput
          v-model="form.goal"
          multiline
          rows="3"
          class="w-full mt-1.5"
          :placeholder="t('filePreview.workflowRequirementGoalPlaceholder')"
          :label="t('filePreview.workflowRequirementGoal')"
          :disabled="busy"
        />
      </label>

      <label class="block">
        <span :class="fieldLabel">{{ t('filePreview.workflowRequirementScope') }}</span>
        <LxInput
          v-model="form.scope"
          multiline
          rows="2"
          class="w-full mt-1.5"
          :placeholder="t('filePreview.workflowRequirementOptionalPlaceholder')"
          :label="t('filePreview.workflowRequirementScope')"
          :disabled="busy"
        />
      </label>

      <label class="block">
        <span :class="fieldLabel">{{ t('filePreview.workflowRequirementDeliverables') }}</span>
        <LxInput
          v-model="form.deliverables"
          multiline
          rows="2"
          class="w-full mt-1.5"
          :placeholder="t('filePreview.workflowRequirementOptionalPlaceholder')"
          :label="t('filePreview.workflowRequirementDeliverables')"
          :disabled="busy"
        />
      </label>

      <label class="block">
        <span :class="fieldLabel">{{ t('filePreview.workflowRequirementConstraints') }}</span>
        <LxInput
          v-model="form.constraints"
          multiline
          rows="2"
          class="w-full mt-1.5"
          :placeholder="t('filePreview.workflowRequirementOptionalPlaceholder')"
          :label="t('filePreview.workflowRequirementConstraints')"
          :disabled="busy"
        />
      </label>

      <div class="flex flex-col gap-2">
        <div class="flex items-center justify-between gap-2">
          <span :class="fieldLabel">{{ t('filePreview.workflowRequirementAttachments') }}</span>
          <button type="button" :disabled="busy" :class="addBtn" @click="addAttachment">
            <svg class="w-3 h-3 shrink-0" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true">
              <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M12 4v16m8-8H4" />
            </svg>
            <span>{{ t('filePreview.workflowRequirementAddAttachment') }}</span>
          </button>
        </div>

        <div
          v-if="attachments.length === 0"
          class="px-3 py-2.5 rounded-xl border border-dashed border-lx-border-subtle text-lx-fs-sm text-lx-faint"
        >
          {{ t('filePreview.workflowRequirementAttachmentsEmpty') }}
        </div>

        <div v-else class="flex flex-col gap-2">
          <div v-for="(row, index) in attachments" :key="row.id" class="flex items-center gap-2">
            <LxInput
              v-model="row.path"
              type="text"
              class="flex-1 min-w-0 font-mono"
              :placeholder="t('filePreview.workflowRequirementAttachmentsPlaceholder')"
              :label="t('filePreview.workflowRequirementAttachmentsPlaceholder')"
              :disabled="busy"
            />
            <button
              type="button"
              :disabled="busy"
              :class="iconBtn"
              :aria-label="t('filePreview.workflowRequirementRemoveAttachment')"
              :title="t('filePreview.workflowRequirementRemoveAttachment')"
              @click="removeAttachment(index)"
            >
              <svg class="w-3.5 h-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true">
                <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M6 18L18 6M6 6l12 12" />
              </svg>
            </button>
          </div>
        </div>
      </div>
    </div>

    <div class="flex items-center justify-end gap-2">
      <button type="button" :disabled="busy" :class="secondaryBtn" @click="emit('close')">
        {{ t('common.cancel') }}
      </button>
      <button type="button" :disabled="!canSubmit" :class="primaryBtn" @click="submit">
        {{ t('filePreview.workflowRequirementSubmit') }}
      </button>
    </div>
  </LxModal>
</template>
