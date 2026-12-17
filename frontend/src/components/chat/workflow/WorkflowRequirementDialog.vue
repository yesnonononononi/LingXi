<script setup lang="ts">
/**
 * 运行需求弹窗：点「运行」时填写本次要达成的目标，提交后随运行冻结。
 *
 * <p>需求只在启动前编辑：提交即发出运行请求并切进运行视图，之后这份文本只作只读展示，
 * 界面不再给修改入口 —— 一个跑起来的目标不能被中途改掉，否则节点的产出与验收标准对不上。</p>
 *
 * <p>版面是「必填目标 → 可折叠附加规格 → 附件路径」三段：附加规格是选填项，收起时不占版面；
 * 展开后「影响范围」「期望产出」在 md 以上并排，窄屏退回单列。附件只作为已确认的路径条目展示，
 * 路径由行内输入框逐条加入（Enter 或点「加入」），不指望用户自己拼分隔符。</p>
 *
 * <p><b>草稿谁写</b>：本弹窗是草稿的唯一写入方 —— 输入停下后自动落本机，内容清空即删键，
 * 「清空」按钮同步删键；提交与关闭前先落一次，免得接着读回上一次的旧内容。
 * 键的读写只在 {@link workflowRequirementDraft} 里，本组件不碰 localStorage。</p>
 *
 * <p><b>表单跟着 {@code draft} 属性走</b>：父组件换了草稿来源（带出上次草稿、启动受理后清空），
 * 表单同步换成那一份 —— 否则卸载收尾那一次写入会把已经失效的旧内容又存回本机。</p>
 */
import {computed, nextTick, onBeforeUnmount, reactive, ref, watch} from 'vue';
import LxInput from '../../common/LxInput.vue';
import LxModal from '../../common/LxModal.vue';
import {t} from '../../../i18n';
import {toast} from '../../../composables/useToast';
import {
  clearRequirementDraft,
  hasRequirementContent,
  saveRequirementDraft,
  type WorkflowRequirementDraft,
} from '../../../composables/workflow/workflowRequirementDraft';
import type {WorkflowId} from '../../../types/workflow';

const props = withDefaults(defineProps<{
  open: boolean;
  /** 草稿归属的模板 id：弹窗按它读写本机草稿 */
  workflowId: WorkflowId;
  /** 弹窗打开时带出的草稿（上次填的那份或空表） */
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
/** 已确认的附件路径：列表里每行一条，重复的路径只留一条。 */
const attachments = ref<string[]>([]);
/** 附加规格折叠状态：默认展开，收起后把版面让给必填项。 */
const specsOpen = ref(true);
/** 行内添加路径的输入行是否展开 */
const addRowOpen = ref(false);
const pathDraft = ref('');
/** 需求描述缺失提示：提交时才置位，填上即清。 */
const goalMissing = ref(false);

const goalInput = ref<InstanceType<typeof LxInput> | null>(null);
const pathInput = ref<InstanceType<typeof LxInput> | null>(null);

/** 当前表单内容：草稿写盘、附件判重、提交都读这一份。 */
const currentDraft = computed<WorkflowRequirementDraft>(() => ({
  goal: form.goal,
  scope: form.scope,
  deliverables: form.deliverables,
  constraints: form.constraints,
  attachments: [...attachments.value],
}));

/** 「已保存草稿 / 无草稿」与自动删键共用一条判据：有内容才算有草稿。 */
const hasDraft = computed<boolean>(() => hasRequirementContent(currentDraft.value));

/** 附加规格已填项数（三项选填：「影响范围」「期望产出」「约束条件」）。 */
const filledSpecCount = computed<number>(() =>
  [form.scope, form.deliverables, form.constraints].filter(value => value.trim().length > 0).length);

/** 需求描述必填：后端同样会拒空白目标，这里让按钮保持不可提交。 */
const canSubmit = computed<boolean>(() => !props.busy && form.goal.trim().length > 0);

/** 自动保存的静默窗口：连续输入期间不反复写 storage。 */
const DRAFT_SAVE_DELAY_MS = 300;
let saveTimer: ReturnType<typeof setTimeout> | null = null;

/** 写一次当前内容：有内容存下来，全空连键一起删。 */
const persistDraft = (): void => {
  const draft = currentDraft.value;
  if (hasRequirementContent(draft)) saveRequirementDraft(props.workflowId, draft);
  else clearRequirementDraft(props.workflowId);
};

/** 立刻落盘并取消待执行的定时器（提交、关闭、清空、清空输入都走这里）。 */
const flushDraft = (): void => {
  if (saveTimer !== null) {
    clearTimeout(saveTimer);
    saveTimer = null;
  }
  persistDraft();
};

/** 输入停下再写；定时器由 flushDraft 与组件卸载收尾。 */
const scheduleDraftSave = (): void => {
  if (saveTimer !== null) clearTimeout(saveTimer);
  saveTimer = setTimeout(() => {
    saveTimer = null;
    persistDraft();
  }, DRAFT_SAVE_DELAY_MS);
};

watch(currentDraft, scheduleDraftSave);

const hydrate = (): void => {
  const draft = props.draft;
  form.goal = draft.goal;
  form.scope = draft.scope;
  form.deliverables = draft.deliverables;
  form.constraints = draft.constraints;
  attachments.value = [...draft.attachments];
  pathDraft.value = '';
  addRowOpen.value = false;
  goalMissing.value = false;
};

watch(() => props.open, open => {
  if (!open) {
    flushDraft();
    return;
  }
  hydrate();
});

watch(() => props.draft, hydrate);

watch(() => form.goal, goal => {
  if (goal.trim().length > 0) goalMissing.value = false;
});

onBeforeUnmount(flushDraft);

/** 展开行内添加行并聚焦输入框，让用户直接敲路径。 */
const openAddRow = (): void => {
  addRowOpen.value = true;
  void nextTick(() => pathInput.value?.focus());
};

const addAttachmentPath = (): void => {
  const path = pathDraft.value.trim();
  if (path.length === 0) return;
  if (attachments.value.includes(path)) {
    toast(t('filePreview.workflowRequirementPathExists'), 'info');
    return;
  }
  attachments.value = [...attachments.value, path];
  pathDraft.value = '';
  addRowOpen.value = false;
};

const removeAttachment = (index: number): void => {
  attachments.value = attachments.value.filter((_, at) => at !== index);
};

/** 清空：表单与本机草稿一起清掉，状态点随之回到「无草稿」。 */
const clearForm = (): void => {
  form.goal = '';
  form.scope = '';
  form.deliverables = '';
  form.constraints = '';
  attachments.value = [];
  pathDraft.value = '';
  addRowOpen.value = false;
  goalMissing.value = false;
  flushDraft();
  toast(t('filePreview.workflowRequirementDraftCleared'), 'info');
};

const submit = (): void => {
  const draft = currentDraft.value;
  if (draft.goal.trim().length === 0) {
    goalMissing.value = true;
    void nextTick(() => goalInput.value?.focus());
    return;
  }
  if (props.busy) return;
  flushDraft();
  emit('submit', {
    goal: draft.goal.trim(),
    scope: draft.scope.trim(),
    deliverables: draft.deliverables.trim(),
    constraints: draft.constraints.trim(),
    attachments: [...draft.attachments],
  });
};

/** 表单内快捷键：Cmd/Ctrl+Enter 走与「开始运行」同一条提交路径（Esc 交给 LxModal）。 */
const onBodyKeydown = (event: KeyboardEvent): void => {
  if (event.key === 'Enter' && (event.metaKey || event.ctrlKey)) {
    event.preventDefault();
    submit();
  }
};
</script>

<template>
  <LxModal
    :open="open"
    :close-on-backdrop="!busy"
    :close-on-esc="!busy"
    overlay-class="z-[99999] bg-lx-surface-hover backdrop-blur-sm transition-all duration-200"
    panel-class="w-full max-w-[680px] max-h-[calc(100vh-2.5rem)] flex flex-col overflow-hidden rounded-2xl border border-lx-border-faint dark:border-lx-border-subtle bg-lx-surface dark:bg-lx-panel-surface shadow-lx-3 transition-all duration-200"
    :aria-label="t('filePreview.workflowRequirementTitle')"
    transition-name="lx-modal"
    @close="emit('close')"
  >
    <header class="flex items-start justify-between gap-4 px-6 pt-4 pb-3.5 shrink-0 border-b border-lx-border-faint dark:border-lx-border-subtle">
      <div class="min-w-0">
        <div class="flex items-center gap-2">
          <h3 class="text-lx-fs-2xl font-semibold text-lx-primary">
            {{ t('filePreview.workflowRequirementTitle') }}
          </h3>
          <span class="px-1.5 py-0.5 rounded text-lx-fs-sm font-medium bg-lx-surface-sunken dark:bg-lx-surface-hover text-lx-muted border border-lx-border-faint">
            {{ t('filePreview.workflowRequirementFrozen') }}
          </span>
        </div>
        <p class="mt-0.5 text-lx-fs-md text-lx-tertiary">
          {{ t('filePreview.workflowRequirementHint') }}
        </p>
      </div>
      <button
        type="button"
        :aria-label="t('common.close')"
        :title="t('common.close')"
        :disabled="busy"
        class="w-7 h-7 -mr-1 -mt-0.5 rounded-lg flex items-center justify-center shrink-0 text-lx-muted hover:text-lx-primary hover:bg-lx-surface-hover transition-colors cursor-pointer disabled:opacity-50 disabled:cursor-not-allowed"
        @click="emit('close')"
      >
        <svg class="w-3.5 h-3.5" viewBox="0 0 14 14" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" aria-hidden="true">
          <path d="M3 3l8 8M11 3l-8 8" />
        </svg>
      </button>
    </header>

    <div class="flex-1 min-h-0 overflow-y-auto scrollbar-thin px-6 py-4 space-y-3.5" @keydown="onBodyKeydown">
      <!-- 必填：需求描述 -->
      <div>
        <label class="block">
          <span class="flex items-center gap-1 mb-1.5 text-lx-fs-lg font-medium text-lx-primary">
            {{ t('filePreview.workflowRequirementGoal') }}
            <span class="text-lx-danger" aria-hidden="true">*</span>
          </span>
          <LxInput
            ref="goalInput"
            v-model="form.goal"
            multiline
            rows="3"
            size="lg"
            class="w-full leading-relaxed resize-none"
            :placeholder="t('filePreview.workflowRequirementGoalPlaceholder')"
            :disabled="busy"
          />
        </label>
        <p v-if="goalMissing" class="mt-1 text-lx-fs-md text-lx-danger">
          {{ t('filePreview.workflowRequirementGoalRequired') }}
        </p>
      </div>

      <!-- 可选：附加规格（可折叠） -->
      <div class="rounded-xl border border-lx-border-subtle bg-lx-surface dark:bg-lx-surface-sunken overflow-hidden">
        <button
          type="button"
          :aria-expanded="specsOpen"
          :disabled="busy"
          class="w-full flex items-center gap-2 px-3.5 py-2 text-left hover:bg-lx-surface-hover transition-colors cursor-pointer disabled:opacity-50 disabled:cursor-not-allowed"
          @click="specsOpen = !specsOpen"
        >
          <svg
            :class="['w-3 h-3 shrink-0 text-lx-muted transition-transform duration-150', specsOpen ? '' : '-rotate-90']"
            viewBox="0 0 12 12"
            fill="none"
            stroke="currentColor"
            stroke-width="1.6"
            stroke-linecap="round"
            stroke-linejoin="round"
            aria-hidden="true"
          >
            <path d="M3 4.5L6 7.5L9 4.5" />
          </svg>
          <span class="text-lx-fs-lg font-medium text-lx-primary">{{ t('filePreview.workflowRequirementSpecs') }}</span>
          <span
            :class="['px-1.5 py-0.5 rounded text-lx-fs-sm font-medium', filledSpecCount > 0 ? 'bg-lx-accent text-lx-on-accent' : 'bg-lx-surface-active text-lx-tertiary']"
          >
            {{ filledSpecCount > 0
              ? t('filePreview.workflowRequirementSpecsFilled', {n: filledSpecCount})
              : t('filePreview.workflowRequirementSpecsOptional') }}
          </span>
        </button>

        <div v-if="specsOpen" class="px-3.5 pt-2 pb-3.5 space-y-2.5 border-t border-lx-border-faint">
          <div class="grid grid-cols-1 md:grid-cols-2 gap-3">
            <label class="block">
              <span class="block mb-1 text-lx-fs-md font-medium text-lx-secondary">
                {{ t('filePreview.workflowRequirementScope') }}
              </span>
              <LxInput
                v-model="form.scope"
                multiline
                rows="3"
                size="md"
                class="w-full leading-relaxed resize-none"
                :placeholder="t('filePreview.workflowRequirementScopePlaceholder')"
                :disabled="busy"
              />
            </label>

            <label class="block">
              <span class="block mb-1 text-lx-fs-md font-medium text-lx-secondary">
                {{ t('filePreview.workflowRequirementDeliverables') }}
              </span>
              <LxInput
                v-model="form.deliverables"
                multiline
                rows="3"
                size="md"
                class="w-full leading-relaxed resize-none"
                :placeholder="t('filePreview.workflowRequirementDeliverablesPlaceholder')"
                :disabled="busy"
              />
            </label>
          </div>

          <label class="block">
            <span class="block mb-1 text-lx-fs-md font-medium text-lx-secondary">
              {{ t('filePreview.workflowRequirementConstraints') }}
            </span>
            <LxInput
              v-model="form.constraints"
              multiline
              rows="2"
              size="md"
              class="w-full leading-relaxed resize-none"
              :placeholder="t('filePreview.workflowRequirementConstraintsPlaceholder')"
              :disabled="busy"
            />
          </label>
        </div>
      </div>

      <!-- 附件路径 -->
      <div>
        <div class="flex items-center justify-between gap-2 mb-1.5">
          <div class="flex items-center gap-1.5">
            <span class="text-lx-fs-lg font-medium text-lx-primary">{{ t('filePreview.workflowRequirementAttachments') }}</span>
            <span class="font-mono px-1.5 py-0.5 rounded bg-lx-surface-sunken text-lx-fs-sm text-lx-muted">{{ attachments.length }}</span>
          </div>
          <button
            type="button"
            :disabled="busy"
            class="px-2.5 py-1 rounded-md text-lx-fs-md font-medium text-lx-secondary bg-lx-surface dark:bg-lx-surface-hover border border-lx-border-subtle hover:border-lx-border-strong hover:bg-lx-surface-sunken transition-colors cursor-pointer disabled:opacity-50 disabled:cursor-not-allowed"
            @click="openAddRow"
          >
            + {{ t('filePreview.workflowRequirementAddAttachment') }}
          </button>
        </div>

        <div v-if="addRowOpen" class="mb-2 p-2 rounded-lg bg-lx-surface dark:bg-lx-surface-sunken border border-lx-border-subtle">
          <div class="flex items-center gap-2">
            <LxInput
              ref="pathInput"
              v-model="pathDraft"
              size="sm"
              class="flex-1 min-w-0 font-mono"
              :placeholder="t('filePreview.workflowRequirementAttachmentsPlaceholder')"
              :label="t('filePreview.workflowRequirementAttachments')"
              :disabled="busy"
              @keydown.enter.prevent="addAttachmentPath"
            />
            <button
              type="button"
              :disabled="busy"
              class="px-3 py-1.5 rounded-md text-lx-fs-md font-medium bg-lx-accent hover:bg-lx-accent-hover text-lx-on-accent transition-colors shrink-0 cursor-pointer disabled:opacity-50 disabled:cursor-not-allowed"
              @click="addAttachmentPath"
            >
              {{ t('filePreview.workflowRequirementAddPathConfirm') }}
            </button>
          </div>
        </div>

        <button
          v-if="attachments.length === 0"
          type="button"
          :disabled="busy"
          class="w-full text-left px-3 py-2.5 rounded-lg border border-dashed border-lx-border-strong bg-lx-canvas-subtle text-lx-fs-md text-lx-muted hover:text-lx-secondary transition-colors cursor-pointer disabled:opacity-50 disabled:cursor-not-allowed"
          @click="openAddRow"
        >
          {{ t('filePreview.workflowRequirementAttachmentsEmpty') }}
        </button>

        <ul v-else class="space-y-1.5">
          <li
            v-for="(path, index) in attachments"
            :key="path"
            class="flex items-center justify-between gap-2 px-3 py-1.5 rounded-lg bg-lx-canvas-subtle border border-lx-border-subtle hover:border-lx-border-strong transition-colors"
          >
            <span class="font-mono text-lx-fs-md text-lx-secondary truncate">{{ path }}</span>
            <button
              type="button"
              :disabled="busy"
              :aria-label="`${t('filePreview.workflowRequirementRemoveAttachment')} ${path}`"
              class="px-1.5 py-0.5 rounded text-lx-fs-sm shrink-0 text-lx-muted hover:text-lx-danger hover:bg-lx-danger-soft transition-colors cursor-pointer disabled:opacity-50 disabled:cursor-not-allowed"
              @click="removeAttachment(index)"
            >
              {{ t('filePreview.workflowRequirementRemoveAttachment') }}
            </button>
          </li>
        </ul>
      </div>
    </div>

    <footer class="flex items-center justify-between gap-3 px-6 py-3 shrink-0 bg-lx-canvas-subtle border-t border-lx-border-faint dark:border-lx-border-subtle">
      <div class="flex items-center gap-1.5 min-w-0 text-lx-fs-md text-lx-muted">
        <span :class="['w-1.5 h-1.5 rounded-full shrink-0', hasDraft ? 'bg-lx-success' : 'bg-lx-border-strong']" aria-hidden="true"></span>
        <span class="truncate">
          {{ hasDraft ? t('filePreview.workflowRequirementDraftSaved') : t('filePreview.workflowRequirementDraftNone') }}
        </span>
      </div>

      <div class="flex items-center gap-2 shrink-0">
        <button
          type="button"
          :disabled="busy"
          class="px-2.5 py-1.5 rounded-lg text-lx-fs-lg font-medium text-lx-muted hover:text-lx-primary hover:bg-lx-surface-active transition-colors cursor-pointer disabled:opacity-50 disabled:cursor-not-allowed"
          @click="clearForm"
        >
          {{ t('filePreview.workflowRequirementClear') }}
        </button>
        <button
          type="button"
          :disabled="busy"
          class="px-3.5 py-1.5 rounded-lg text-lx-fs-lg font-medium text-lx-secondary bg-lx-surface border border-lx-border-subtle hover:border-lx-border-strong hover:bg-lx-surface-sunken transition-colors cursor-pointer disabled:opacity-50 disabled:cursor-not-allowed"
          @click="emit('close')"
        >
          {{ t('common.cancel') }}
        </button>
        <button
          type="button"
          :disabled="!canSubmit"
          class="px-4 py-1.5 rounded-lg text-lx-fs-lg font-medium bg-lx-accent hover:bg-lx-accent-hover active:bg-lx-accent-pressed text-lx-on-accent transition-colors cursor-pointer disabled:bg-lx-surface-active disabled:text-lx-faint disabled:cursor-not-allowed"
          @click="submit"
        >
          {{ t('filePreview.workflowRequirementSubmit') }}
        </button>
      </div>
    </footer>
  </LxModal>
</template>
