<script setup lang="ts">
import {computed, inject, ref} from 'vue';
import type {PromptCardData} from '../../types/chat';
import {PLAN_PREVIEW_KEY} from '../../types/previewPanel';
import {DECIDE_TOOL_CALL_KEY} from '../../types/toolDecision';
import {
  CARD_SHELL_CLASS,
  type CardTone,
  cardToneClass
} from '../../utils/cardUi';
import {canDecideCard} from '../../utils/toolCallCard';
import {useI18n} from '../../i18n';
import {toast} from '../../composables/useToast';

const props = defineProps<{
  /** 统一卡片数据（PLAN 计划审批） */
  promptCard: PromptCardData;
  /** 卡片所属会话；审批接口据此定位生效计划书（缺省时回落到 promptCard.conversationId） */
  sessionId?: string | number;
  isDark?: boolean;
}>();

const { t } = useI18n();

const decideToolCall = inject(DECIDE_TOOL_CALL_KEY, null);
const openPlanPreview = inject(PLAN_PREVIEW_KEY, null);

const isSubmitting = ref(false);

const isPending = computed(() => canDecideCard(props.promptCard, 'APPROVE'));
const planTitle = computed(() => props.promptCard.title || t('chat.plan.defaultTitle'));
const decisions = computed(() => props.promptCard.decisions ?? []);
const hasDecisions = computed(() => decisions.value.length > 0);
const decidedCount = computed(() => Object.keys(props.promptCard.decisionAnswers ?? {}).length);
const planExcerpt = computed(() => {
  const raw = String(props.promptCard.content ?? '');
  if (!raw.trim()) return '';
  // 只剥 Markdown 的**结构标记**：标题/列表记号、行内强调、链接语法。
  // 不能像以前那样把 - _ | 当标记一律换成空格——那会把 plan-0、lingxi-harness-agent
  // 这类真实标识符改写成「plan 0」，摘要里出现并不存在的文字。
  return raw
    .replace(/```[\s\S]*?```/g, ' ')
    .replace(/^\s{0,3}(#{1,6}|[-*+]|\d+\.)\s+/gm, ' ')
    .replace(/\[([^\]]*)\]\([^)]*\)/g, '$1')
    .replace(/[*`]+/g, '')
    .replace(/\s+/g, ' ')
    .trim()
    .slice(0, 140);
});
const cardSummary = computed(() => props.promptCard.summary?.trim() || planExcerpt.value);
const outcome = computed(() => String(props.promptCard.outcome ?? '').trim().toUpperCase());

const statusTone = computed<CardTone>(() => {
  if (outcome.value === 'APPROVED') return 'approved';
  if (outcome.value === 'REJECTED') return 'rejected';
  if (isPending.value) return 'pending';
  return 'unknown';
});

const statusLabel = computed(() => {
  if (outcome.value === 'APPROVED') return t('chat.plan.statusApproved');
  if (outcome.value === 'REJECTED') return t('chat.plan.statusRejected');
  if (isPending.value) return t('chat.plan.statusPendingReview');
  if (props.promptCard.status === 'preparing') return t('chat.plan.statusPreparing');
  if (props.promptCard.status === 'in_progress') return t('chat.plan.statusInProgress');
  if (props.promptCard.status === 'pending') return props.promptCard.unavailableReason || t('chat.plan.statusSyncing');
  return t('chat.plan.statusUnknown');
});

const planTabId = computed(() => {
  return String(props.promptCard.toolCallId || planTitle.value);
});

const handleOpenPlan = () => {
  openPlanPreview?.({
    id: planTabId.value,
    title: planTitle.value,
    promptCard: props.promptCard,
    sessionId: props.sessionId
  });
};

/** 提交审批决定；带待拍板项的计划不允许在列表卡片跳过拍板直接批准。 */
const decide = async (approved: boolean) => {
  if (isSubmitting.value || !isPending.value) return;
  if (approved && hasDecisions.value) {
    handleOpenPlan();
    return;
  }

  const conversationId = props.promptCard.conversationId
    ?? (props.sessionId != null && props.sessionId !== '' ? String(props.sessionId) : '');
  if (!conversationId) {
    toast(t('chat.plan.missingConversation'), 'danger');
    return;
  }

  const toolCallId = props.promptCard.toolCallId;
  if (!toolCallId) {
    toast(t('chat.plan.missingToolCallId'), 'danger');
    return;
  }
  if (!decideToolCall) {
    toast(t('chat.plan.noEventStream'), 'danger');
    return;
  }

  isSubmitting.value = true;
  try {
    await decideToolCall({
      conversationId: String(conversationId),
      toolCallId: String(toolCallId),
      action: approved ? 'APPROVE' : 'REJECT',
      text: '',
      expectedVersion: props.promptCard.version ?? null
    });
  } catch (err: unknown) {
    toast((err instanceof Error ? err.message : '') || (approved ? t('chat.plan.approveFailed') : t('chat.plan.rejectFailed')), 'danger');
  } finally {
    isSubmitting.value = false;
  }
};
</script>

<template>
  <div
    data-testid="plan-card"
    :class="[
      CARD_SHELL_CLASS,
      'w-full cursor-pointer transition-colors',
      isDark ? 'bg-lx-panel-surface border-lx-border-strong hover:border-lx-border-strong' : 'bg-lx-surface border-lx-border/90 hover:border-lx-border-strong'
    ]"
    @click="handleOpenPlan"
  >
    <div class="flex flex-col gap-2.5 p-4">
      <div class="flex flex-col gap-1 min-w-0">
        <div class="flex items-center gap-2 min-w-0">
          <span class="text-sm font-semibold truncate" :class="isDark ? 'text-lx-primary-soft' : 'text-lx-primary'">
            {{ planTitle }}
          </span>
          <span
            v-if="isPending && hasDecisions"
            data-testid="plan-pending-decisions-badge"
            class="shrink-0 px-2 py-0.5 rounded-md text-xs font-medium border"
            :class="isDark ? 'border-lx-border-strong text-lx-secondary bg-lx-surface-hover' : 'border-lx-border text-lx-secondary bg-lx-surface-sunken'"
          >
            {{ t('chat.plan.pendingDecisionsCount', { count: decisions.length }) }}
          </span>
        </div>
        <p
          v-if="cardSummary"
          class="m-0 text-xs truncate"
          :class="isDark ? 'text-lx-muted' : 'text-lx-faint'"
        >
          {{ cardSummary }}
        </p>
      </div>

      <button
        v-if="isPending && hasDecisions"
        type="button"
        data-testid="plan-review-decisions-button"
        class="self-start px-5 py-1.5 rounded-lg bg-lx-accent hover:bg-lx-accent-hover text-lx-on-accent text-xs font-medium transition-colors cursor-pointer focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-lx-accent/50"
        @click.stop="handleOpenPlan"
      >
        {{ t('chat.plan.reviewAndDecideAction') }}
      </button>

      <button
        v-else-if="isPending"
        type="button"
        data-testid="plan-execute-button"
        :disabled="isSubmitting"
        class="self-start px-5 py-1.5 rounded-lg bg-lx-accent hover:bg-lx-accent-hover disabled:opacity-50 text-lx-on-accent text-xs font-medium transition-colors cursor-pointer focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-lx-accent/50"
        @click.stop="decide(true)"
      >
        {{ t('chat.plan.executeAction') }}
      </button>

      <div v-else class="flex items-center gap-2 flex-wrap">
        <div
          :class="['text-xs px-3 py-1.5 rounded-lg font-medium', cardToneClass(statusTone, isDark)]"
        >
          {{ statusLabel }}
        </div>
        <span
          v-if="decidedCount > 0"
          data-testid="plan-decided-count-tag"
          class="text-xs px-2.5 py-1 rounded-lg border font-medium"
          :class="isDark ? 'border-lx-border-subtle text-lx-muted' : 'border-lx-border/80 text-lx-muted'"
        >
          {{ t('chat.plan.decidedCountTag', { count: decidedCount }) }}
        </span>
      </div>
    </div>
  </div>
</template>
