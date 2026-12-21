<script setup lang="ts">
import {computed, inject, ref} from 'vue';
import type {PromptCardData} from '../../types/chat';
import {DECIDE_TOOL_CALL_KEY} from '../../types/toolDecision';
import {useCopyFeedback} from '../../composables/useCopyFeedback';
import {APPROVE_ACTION, normalizeOutcome, resolveApprovalState} from '../../utils/approvalOutcome';
import {canDecideCard} from '../../utils/toolCallCard';
import {
  CARD_SURFACE_SHELL_CLASS,
  type CardTone,
  cardToneClass
} from '../../utils/cardUi';
import {useI18n} from '../../i18n';
import {toast} from '../../composables/useToast';

const props = defineProps<{
  /** 统一卡片数据（COMMAND 命令审批 / FILE_WRITE 文件改动审批 / BROWSER 浏览器敏感操作审批） */
  promptCard: PromptCardData;
  sessionId?: string | number;
  isDark?: boolean;
  docked?: boolean;
}>();

const { t } = useI18n();

/**
 * 由视图层注入的决策提交：走 JSON 回执，**不再消费请求级流**。
 * 恢复期的实时内容由会话级 v3 流渲染；本回调只负责提交并回执结果。
 */
const decideToolCall = inject(DECIDE_TOOL_CALL_KEY, null);

const isSubmitting = ref(false);
const submittingAction = ref<'approve' | 'reject' | null>(null);
// 复制反馈（布尔键控；见 composables/useCopyFeedback.ts）
const { isCopied: copied, copy: copyRaw } = useCopyFeedback();

/**
 * 本组件同时承载三种审批形态：命令（正文是命令行）、文件改动（正文是目标路径）
 * 与浏览器敏感操作（正文是待批准的动作）。
 *
 * <p>三者的批准/拒绝语义完全一致，只有正文来源与已决文案不同 —— 不为此拆成多个组件，
 * 否则提交、按钮门控、错误提示这几段会各写一份，迟早漂移。</p>
 */
const isFileWrite = computed(() => props.promptCard.kind === 'FILE_WRITE');
const isBrowser = computed(() => props.promptCard.kind === 'BROWSER');
/** 正文：命令审批取命令行，文件改动审批取目标路径，浏览器审批取敏感动作名 */
const primaryText = computed(() => props.promptCard.command || props.promptCard.path || props.promptCard.content || '');
/** 模型声明的意图（content.intention）；浏览器审批则展示动作目标摘要 */
const targetIntention = computed(() => isBrowser.value ? (props.promptCard.target || '') : (props.promptCard.intention || ''));
/** 复制按钮文案随形态变 */
const copyActionLabel = computed(() => isFileWrite.value ? t('chat.approval.copyPath') : t('chat.approval.copyCommand'));
/** 已决态文案随形态变，避免「已批准执行该命令」出现在其它形态的卡上 */
const approvedLabel = computed(() => {
  if (isFileWrite.value) return t('chat.approval.fileApproved');
  return isBrowser.value ? t('chat.approval.browserApproved') : t('chat.approval.approved');
});
const rejectedLabel = computed(() => {
  if (isFileWrite.value) return t('chat.approval.fileRejected');
  return isBrowser.value ? t('chat.approval.browserRejected') : t('chat.approval.rejected');
});

/**
 * 是否可操作：**叠加权威 `pending`**（= type==='PROMISE' && status==='pending'），
 * 再要求后端动作集合含 APPROVE。只判 allowedActions 会被「已决但残留动作」的脏数据骗过。
 */
const isPending = computed(() => canDecideCard(props.promptCard, APPROVE_ACTION));
/** 数据不可用（tool_call 缺行 / content 解析失败） */
const isUnavailable = computed(() => props.promptCard.unavailable === true);

/** 结论：raw_output.outcome（APPROVED/REJECTED/CANCELLED/SUCCEEDED/FAILED/TIMED_OUT） */
const outcome = computed(() => normalizeOutcome(props.promptCard.outcome));

/** 已决断（不可再操作）：不再 pending，或数据不可用 */
const isResolved = computed(() => isUnavailable.value || !isPending.value);

const resolvedStatus = computed(() => {
  if (isUnavailable.value) return null;
  // 契约 §3：结论缺失/无法识别 = 状态未知，绝不臆断为「已批准」。
  return resolveApprovalState(outcome.value, isPending.value);
});

/** 已决态提示横幅语义色 */
const headerTone = computed<CardTone>(() => {
  if (!isResolved.value) return 'pending';
  if (resolvedStatus.value === 'approved') return 'approved';
  if (resolvedStatus.value === 'rejected') return 'rejected';
  return 'unknown';
});

// 复制正文（保留原有「空文本不复制」守卫）
const copyText = () => {
  const text = primaryText.value;
  if (!text) return;
  void copyRaw(text);
};

// 允许/批准执行
const submit = async (approved: boolean) => {
  if (isSubmitting.value || isResolved.value) return;
  const conversationId = props.promptCard.conversationId
    ?? (props.sessionId != null && props.sessionId !== '' ? String(props.sessionId) : '');
  const toolCallId = props.promptCard.toolCallId;
  if (!conversationId || !toolCallId || !decideToolCall) {
    toast(t('chat.approval.infoIncomplete'), 'danger');
    return;
  }
  isSubmitting.value = true;
  submittingAction.value = approved ? 'approve' : 'reject';

  try {
    await decideToolCall({
      conversationId: String(conversationId),
      toolCallId: String(toolCallId),
      action: approved ? 'APPROVE' : 'REJECT',
      expectedVersion: props.promptCard.version ?? null
    });
    // 卡片状态一律以回执携带的工具实体与后续 v3 事件为准，不在此自行改写。
  } catch (err: any) {
    toast(err?.message || t('chat.approval.submitFailed'), 'danger');
  } finally {
    isSubmitting.value = false;
    submittingAction.value = null;
  }
};

const handleApprove = () => submit(true);
const handleReject = () => submit(false);
</script>

<template>
  <div
    :class="[
      docked ? 'w-full rounded-2xl bg-lx-canvas shadow-lx-2 transition-colors' : CARD_SURFACE_SHELL_CLASS,
      'border',
      isDark ? 'border-lx-border-subtle' : 'border-lx-border/90'
    ]"
  >
    <div class="px-4 py-3.5">
      <!-- 1. 命令 / 目标路径（视觉焦点，稍微加粗；右上角提供文字复制按钮） -->
      <div v-if="primaryText" class="group relative pr-14">
        <div class="scrollbar-thin max-h-36 overflow-y-auto break-all font-mono text-lx-fs-lg font-semibold leading-snug text-lx-primary select-text">{{ primaryText }}</div>

        <button
          v-if="!isBrowser"
          type="button"
          @click="copyText"
          :aria-label="copyActionLabel"
          :title="copyActionLabel"
          :class="[
            'absolute right-0 top-0 cursor-pointer rounded-md px-1.5 py-0.5 text-xs font-medium transition focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-lx-border/50',
            copied ? 'text-lx-success' : 'text-lx-muted hover:bg-lx-surface-hover hover:text-lx-primary'
          ]"
        >
          {{ copied ? t('common.copied') : t('common.copy') }}
        </button>
      </div>

      <!-- 2. 意图说明（独立成行，小字浅灰） -->
      <p v-if="targetIntention" :class="['break-words text-xs leading-relaxed text-lx-muted', primaryText ? 'mt-1' : '']">
        {{ targetIntention }}
      </p>

      <!-- 已决断状态提示（历史或审批完成后的最小状态回显） -->
      <div
        v-if="isResolved"
        :class="['mt-2.5 flex items-center gap-2 rounded-xl px-3 py-2 text-xs font-medium select-none', cardToneClass(headerTone, isDark)]"
      >
        <svg v-if="resolvedStatus === 'approved'" class="w-3.5 h-3.5 flex-shrink-0" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true">
          <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M5 13l4 4L19 7" />
        </svg>
        <svg v-else-if="resolvedStatus === 'rejected'" class="w-3.5 h-3.5 flex-shrink-0" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true">
          <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M6 18L18 6M6 6l12 12" />
        </svg>
        <svg v-else class="w-3.5 h-3.5 flex-shrink-0" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true">
          <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M12 8v4m0 4h.01M21 12a9 9 0 11-18 0 9 9 0 0118 0z" />
        </svg>
        <span>{{ isUnavailable ? t('chat.approval.resolvedUnavailable') : resolvedStatus === 'approved' ? approvedLabel : resolvedStatus === 'rejected' ? rejectedLabel : promptCard.status === 'preparing' ? t('chat.approval.preparing') : promptCard.unavailableReason || t('chat.approval.statusUnknown') }}</span>
      </div>

      <!-- 3. 操作行：右对齐 拒绝 / 批准 -->
      <div v-if="!isResolved" class="mt-3 flex select-none items-center justify-end gap-2">
        <button
          type="button"
          :disabled="isSubmitting"
          data-testid="approval-reject"
          class="inline-flex min-h-7 items-center justify-center gap-1.5 rounded-lg px-2.5 py-1 text-xs font-medium text-lx-tertiary transition hover:bg-lx-danger-soft/70 hover:text-lx-danger cursor-pointer focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-lx-border/50 disabled:cursor-not-allowed disabled:opacity-50"
          @click="handleReject"
        >
          <svg v-if="submittingAction === 'reject'" class="w-3.5 h-3.5 animate-spin" fill="none" viewBox="0 0 24 24" aria-hidden="true">
            <circle class="opacity-25" cx="12" cy="12" r="10" stroke="currentColor" stroke-width="4" />
            <path class="opacity-75" fill="currentColor" d="M4 12a8 8 0 018-8v8H4z" />
          </svg>
          <span>{{ t('chat.approval.rejectAction') }}</span>
        </button>

        <button
          type="button"
          :disabled="isSubmitting"
          data-testid="approval-approve"
          class="inline-flex min-h-7 items-center justify-center gap-1.5 rounded-lg bg-lx-accent px-3.5 py-1 text-xs font-medium text-lx-on-accent transition hover:bg-lx-accent-hover cursor-pointer focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-lx-border/50 disabled:cursor-not-allowed disabled:opacity-50"
          @click="handleApprove"
        >
          <svg v-if="submittingAction === 'approve'" class="w-3.5 h-3.5 animate-spin" fill="none" viewBox="0 0 24 24" aria-hidden="true">
            <circle class="opacity-25" cx="12" cy="12" r="10" stroke="currentColor" stroke-width="4" />
            <path class="opacity-75" fill="currentColor" d="M4 12a8 8 0 018-8v8H4z" />
          </svg>
          <span>{{ t('chat.approval.approveAction') }}</span>
        </button>
      </div>
    </div>
  </div>
</template>
