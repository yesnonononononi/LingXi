<script setup lang="ts">
import {computed, inject, nextTick, ref, watch} from 'vue';
import type {PlanPreviewTab} from '../../types/previewPanel';
import {DECIDE_TOOL_CALL_KEY} from '../../types/toolDecision';
import type {CardTone} from '../../utils/cardUi';
import {canDecideCard} from '../../utils/toolCallCard';
import MarkdownRenderer from './MarkdownRenderer.vue';
import LxInput from '../common/LxInput.vue';
import {useI18n} from '../../i18n';
import {toast} from '../../composables/useToast';
import CopyStateIcon from '../common/CopyStateIcon.vue';
import {useCopyFeedback} from '../../composables/useCopyFeedback';

const props = defineProps<{
  tab: PlanPreviewTab;
  isDark?: boolean;
}>();

const emit = defineEmits<{
  (e: 'insertTip', text: string): void;
}>();

const { t } = useI18n();
const decideToolCall = inject(DECIDE_TOOL_CALL_KEY, null);

const tipText = ref('');
const isSubmitting = ref(false);
const selectedAnswers = ref<Record<string, string>>({});
const customModes = ref<Record<string, boolean>>({});
const customInputs = ref<Record<string, string>>({});
const customInputRefs = new Map<string, { focus: () => void }>();

watch(
  () => props.tab.promptCard.toolCallId,
  () => {
    selectedAnswers.value = {};
    customModes.value = {};
    customInputs.value = {};
    customInputRefs.clear();
  }
);

const isPending = computed(() => canDecideCard(props.tab.promptCard, 'APPROVE'));
const planBody = computed(() => props.tab.promptCard.content || '');
const planTitle = computed(() => props.tab.promptCard.title || props.tab.title || t('chat.plan.defaultTitle'));
const outcome = computed(() => String(props.tab.promptCard.outcome ?? '').trim().toUpperCase());
const decisions = computed(() => props.tab.promptCard.decisions ?? []);
const hasDecisions = computed(() => decisions.value.length > 0);
const resolvedAnswers = computed(() => props.tab.promptCard.decisionAnswers ?? {});

const answeredCount = computed(() => {
  let count = 0;
  for (const item of decisions.value) {
    if ((selectedAnswers.value[item.id] ?? '').trim().length > 0) {
      count += 1;
    }
  }
  return count;
});

const allDecisionsAnswered = computed(() => !hasDecisions.value || answeredCount.value === decisions.value.length);
const isApproveDisabled = computed(() => isSubmitting.value || (hasDecisions.value && !allDecisionsAnswered.value));

const {isCopied, copy} = useCopyFeedback();
/** 复制计划书完整正文：与预览渲染的是同一份 content，不夹带未提交的 Tip 草稿 */
const copyPlanContent = (): Promise<boolean> => copy(planBody.value);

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
  if (props.tab.promptCard.status === 'preparing') return t('chat.plan.statusPreparing');
  if (props.tab.promptCard.status === 'in_progress') return t('chat.plan.statusInProgress');
  if (props.tab.promptCard.status === 'pending') return props.tab.promptCard.unavailableReason || t('chat.plan.statusSyncing');
  return t('chat.plan.statusUnknown');
});

const setCustomInputRef = (id: string, el: unknown) => {
  if (el && typeof (el as { focus?: unknown }).focus === 'function') {
    customInputRefs.set(id, el as { focus: () => void });
  } else {
    customInputRefs.delete(id);
  }
};

const isOptionSelected = (id: string, option: string) =>
  !customModes.value[id] && selectedAnswers.value[id] === option;

const selectOption = (id: string, option: string) => {
  if (!isPending.value) return;
  customModes.value = { ...customModes.value, [id]: false };
  selectedAnswers.value = { ...selectedAnswers.value, [id]: option };
};

const selectCustom = (id: string) => {
  if (!isPending.value) return;
  customModes.value = { ...customModes.value, [id]: true };
  selectedAnswers.value = {
    ...selectedAnswers.value,
    [id]: (customInputs.value[id] ?? '').trim(),
  };
  void nextTick(() => customInputRefs.get(id)?.focus());
};

const onCustomFocus = (id: string) => {
  if (!isPending.value) return;
  customModes.value = { ...customModes.value, [id]: true };
  selectedAnswers.value = {
    ...selectedAnswers.value,
    [id]: (customInputs.value[id] ?? '').trim(),
  };
};

const onCustomInput = (id: string, value: string) => {
  if (!isPending.value) return;
  customInputs.value = { ...customInputs.value, [id]: value };
  customModes.value = { ...customModes.value, [id]: true };
  selectedAnswers.value = { ...selectedAnswers.value, [id]: value.trim() };
};

const collectSubmittedAnswers = (): Record<string, string> | undefined => {
  if (!hasDecisions.value) return undefined;
  const result: Record<string, string> = {};
  for (const item of decisions.value) {
    const answer = (selectedAnswers.value[item.id] ?? '').trim();
    if (answer) {
      result[item.id] = answer;
    }
  }
  return Object.keys(result).length > 0 ? result : undefined;
};

const handleInsertTip = () => {
  const trimmed = tipText.value.trim();
  if (!trimmed) return;
  emit('insertTip', trimmed);
};

const decide = async (approved: boolean) => {
  if (isSubmitting.value || !isPending.value) return;
  if (approved && !allDecisionsAnswered.value) return;

  const conversationId = props.tab.promptCard.conversationId
    ?? (props.tab.sessionId != null && props.tab.sessionId !== '' ? String(props.tab.sessionId) : '');
  if (!conversationId) {
    toast(t('chat.plan.missingConversation'), 'danger');
    return;
  }

  const toolCallId = props.tab.promptCard.toolCallId;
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
      text: tipText.value.trim(),
      decisionAnswers: collectSubmittedAnswers(),
      expectedVersion: props.tab.promptCard.version ?? null
    });
  } catch (err: unknown) {
    toast((err instanceof Error ? err.message : '') || (approved ? t('chat.plan.approveFailed') : t('chat.plan.rejectFailed')), 'danger');
  } finally {
    isSubmitting.value = false;
  }
};
</script>

<template>
  <div class="plan-preview-view" :class="{ 'is-dark': isDark }">
    <header class="plan-preview-header">
      <div class="plan-preview-title-wrap">
        <span class="plan-preview-kicker">{{ t('chat.plan.implementPlanTab') }}</span>
        <h2 class="plan-preview-title">{{ planTitle }}</h2>
      </div>
      <div class="plan-header-actions">
        <button
          type="button"
          data-testid="plan-copy-content"
          class="plan-copy-btn"
          :disabled="!planBody"
          :title="isCopied ? t('common.copied') : t('chat.plan.copyPlanContent')"
          :aria-label="t('chat.plan.copyPlanContent')"
          @click="copyPlanContent"
        >
          <CopyStateIcon :copied="isCopied" />
        </button>
        <span :class="['plan-status-text', statusTone === 'rejected' ? 'text-lx-danger' : (tab.promptCard.status === 'in_progress' || tab.promptCard.status === 'preparing') ? 'lx-sweep-text' : 'text-lx-muted']">{{ statusLabel }}</span>
      </div>
    </header>

    <div class="plan-preview-body" data-testid="plan-preview-content">
      <MarkdownRenderer v-if="planBody" :content="planBody" :is-dark="isDark" />
      <div v-else class="plan-empty">{{ t('filePreview.noContent') }}</div>

      <section
        v-if="hasDecisions"
        class="plan-decisions-section"
        data-testid="plan-decisions-section"
      >
        <div class="plan-decisions-header">
          <h3 class="plan-decisions-title">{{ t('chat.plan.decisionsTitle') }}</h3>
          <span v-if="isPending" class="plan-decisions-progress" data-testid="plan-decisions-progress">
            {{ t('chat.plan.decisionsProgress', { answered: answeredCount, total: decisions.length }) }}
          </span>
        </div>

        <div class="plan-decisions-list">
          <fieldset
            v-for="(item, qIndex) in decisions"
            :key="item.id"
            class="plan-decision-group"
          >
            <legend class="plan-decision-question">
              {{ qIndex + 1 }}. {{ item.question }}
            </legend>

            <div v-if="isPending" class="space-y-2 mt-2">
              <button
                v-for="(option, optIndex) in item.options"
                :key="optIndex"
                type="button"
                :aria-pressed="isOptionSelected(item.id, option)"
                @click="selectOption(item.id, option)"
                :class="[
                  'w-full text-left flex items-start sm:items-center gap-2.5 p-2.5 rounded-xl border transition-all cursor-pointer select-none group focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-lx-accent/50',
                  isOptionSelected(item.id, option)
                    ? (isDark ? 'bg-lx-surface-hover border-lx-border-strong' : 'bg-lx-surface border-lx-border-strong ring-1 ring-lx-border-strong/10')
                    : (isDark ? 'border-lx-border-subtle bg-lx-surface hover:bg-lx-surface-hover hover:border-lx-border-strong' : 'border-lx-border/75 bg-lx-surface hover:bg-lx-canvas-subtle/70 hover:border-lx-border-strong')
                ]"
              >
                <span
                  :class="[
                    'w-6 h-6 rounded-md flex items-center justify-center text-xs font-semibold flex-shrink-0 transition-colors mt-0.5 sm:mt-0',
                    isOptionSelected(item.id, option)
                      ? 'bg-lx-surface text-lx-primary'
                      : (isDark ? 'bg-lx-surface-hover text-lx-muted group-hover:text-lx-secondary' : 'bg-lx-surface-sunken text-lx-muted group-hover:text-lx-primary-soft')
                  ]"
                >
                  {{ optIndex + 1 }}
                </span>
                <span :class="['text-sm font-medium transition-colors whitespace-pre-wrap break-words flex-1 min-w-0', isDark ? 'text-lx-primary-soft' : 'text-lx-primary']">
                  {{ option }}
                </span>
              </button>

              <div
                @click="selectCustom(item.id)"
                :class="[
                  'flex items-center gap-3 p-2.5 rounded-xl border transition-all cursor-text',
                  customModes[item.id]
                    ? (isDark ? 'bg-lx-surface-hover border-lx-border-strong' : 'bg-lx-surface border-lx-border-strong ring-1 ring-lx-border-strong/10')
                    : (isDark ? 'border-lx-border-subtle bg-lx-surface hover:bg-lx-surface-hover hover:border-lx-border-strong' : 'border-lx-border/75 bg-lx-surface hover:bg-lx-canvas-subtle/70 hover:border-lx-border-strong')
                ]"
              >
                <div
                  :class="[
                    'w-6 h-6 rounded-md flex items-center justify-center flex-shrink-0 transition-colors',
                    customModes[item.id]
                      ? 'bg-lx-surface text-lx-primary'
                      : (isDark ? 'bg-lx-surface-hover text-lx-faint' : 'bg-lx-surface-sunken text-lx-muted')
                  ]"
                >
                  <svg class="w-3.5 h-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true">
                    <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M15.232 5.232l3.536 3.536m-2.036-5.036a2.5 2.5 0 113.536 3.536L6.5 21.036H3v-3.572L16.732 3.732z" />
                  </svg>
                </div>
                <LxInput
                  :id="`plan-decision-custom-${item.id}`"
                  :ref="(el: unknown) => setCustomInputRef(item.id, el)"
                  :model-value="customInputs[item.id] ?? ''"
                  @update:model-value="(val: string | number | null | undefined) => onCustomInput(item.id, String(val ?? ''))"
                  @focus="onCustomFocus(item.id)"
                  type="text"
                  variant="plain"
                  size="lg"
                  :placeholder="t('chat.choice.customAnswerPlaceholder')"
                  class="w-full text-lx-primary-soft"
                />
              </div>
            </div>

            <div
              v-else
              class="plan-decision-resolved"
              data-testid="plan-decision-resolved-answer"
            >
              {{ resolvedAnswers[item.id] || t('chat.plan.decisionUnanswered') }}
            </div>
          </fieldset>
        </div>
      </section>
    </div>

    <footer class="plan-preview-footer">
      <div class="plan-tip-header">
        <span>{{ t('chat.plan.tipHeader') }}</span>
      </div>
      <div class="plan-tip-row">
        <LxInput
          v-model="tipText"
          multiline
          rows="2"
          :placeholder="t('chat.plan.tipPlaceholder')"
          class="w-full resize-none"
        ></LxInput>
        <div class="plan-tip-actions">
          <span
            v-if="isPending && hasDecisions && !allDecisionsAnswered"
            role="status"
            aria-live="polite"
            class="plan-decisions-hint"
            data-testid="plan-decisions-incomplete-hint"
          >
            {{ t('chat.plan.decisionsIncompleteHint', { count: decisions.length }) }}
          </span>
          <button
            type="button"
            data-testid="plan-insert-tip"
            class="plan-btn-secondary"
            :disabled="!tipText.trim()"
            @click="handleInsertTip"
          >
            {{ t('chat.plan.insertTip') }}
          </button>
          <template v-if="isPending">
            <button
              type="button"
              class="plan-btn-danger"
              :disabled="isSubmitting"
              @click="decide(false)"
            >
              {{ t('chat.plan.rejectAction') }}
            </button>
            <button
              type="button"
              data-testid="plan-tab-execute"
              class="plan-btn-primary"
              :disabled="isApproveDisabled"
              @click="decide(true)"
            >
              {{ t('chat.plan.executeAction') }}
            </button>
          </template>
        </div>
      </div>
    </footer>
  </div>
</template>

<style scoped>
.plan-preview-view {
  display: flex;
  flex-direction: column;
  flex: 1 1 0%;
  min-height: 0;
  min-width: 0;
  background: var(--file-bg, var(--lx-surface));
  color: inherit;
}
.plan-preview-header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  padding: 14px 18px;
  border-bottom: 1px solid var(--file-line, var(--lx-border-subtle));
  flex-shrink: 0;
}
.plan-preview-title-wrap {
  display: flex;
  flex-direction: column;
  gap: 3px;
  min-width: 0;
  flex: 1;
}
.plan-preview-kicker {
  font-size: var(--lx-font-size-xs, 11px);
  color: var(--file-muted, var(--lx-text-muted));
  font-weight: 500;
}
.plan-preview-title {
  margin: 0;
  font-size: var(--lx-font-size-xl, 15px);
  font-weight: 600;
  line-height: 1.4;
  word-break: break-word;
}
.plan-header-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}
.plan-copy-btn {
  display: inline-grid;
  place-items: center;
  width: 26px;
  height: 26px;
  padding: 0;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: var(--file-muted, var(--lx-text-muted));
  cursor: pointer;
  transition: background-color 150ms ease, color 150ms ease;
}
.plan-copy-btn:hover:not(:disabled) {
  background: var(--file-tab, var(--lx-surface-sunken));
  color: inherit;
}
.plan-status-text {
  flex-shrink: 0;
  font-size: var(--lx-font-size-xs, 11px);
  font-weight: 500;
}
.plan-preview-body {
  flex: 1 1 0%;
  min-height: 0;
  overflow-y: auto;
  padding: 16px 20px;
  font-size: var(--lx-font-size-md, 13px);
  line-height: 1.65;
}
.plan-empty {
  height: 100%;
  display: grid;
  place-items: center;
  color: var(--file-muted, var(--lx-text-muted));
  font-size: var(--lx-font-size-md, 13px);
}
.plan-decisions-section {
  margin-top: 20px;
  padding-top: 16px;
  border-top: 1px solid var(--file-line, var(--lx-border-subtle));
}
.plan-decisions-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 12px;
}
.plan-decisions-title {
  margin: 0;
  font-size: var(--lx-font-size-lg, 14px);
  font-weight: 600;
}
.plan-decisions-progress {
  font-size: var(--lx-font-size-xs, 11px);
  color: var(--file-muted, var(--lx-text-muted));
  font-weight: 500;
}
.plan-decisions-list {
  display: flex;
  flex-direction: column;
  gap: 16px;
}
.plan-decision-group {
  margin: 0;
  padding: 0;
  border: 0;
  min-width: 0;
}
.plan-decision-question {
  padding: 0;
  font-size: var(--lx-font-size-md, 13px);
  font-weight: 600;
  line-height: 1.5;
  word-break: break-word;
}
.plan-decision-resolved {
  margin-top: 6px;
  padding: 8px 12px;
  border-radius: 10px;
  border: 1px solid var(--file-line, var(--lx-border-subtle));
  font-size: var(--lx-font-size-sm, 12px);
  color: var(--file-muted, var(--lx-text-muted));
  word-break: break-word;
}
.plan-decisions-hint {
  margin-inline-end: auto;
  font-size: var(--lx-font-size-xs, 11px);
  color: var(--file-muted, var(--lx-text-muted));
}
.plan-preview-footer {
  flex-shrink: 0;
  padding: 12px 16px;
  border-top: 1px solid var(--file-line, var(--lx-border-subtle));
  background: var(--file-bg, var(--lx-surface));
}
.plan-tip-header {
  font-size: var(--lx-font-size-sm, 12px);
  font-weight: 500;
  color: var(--file-muted, var(--lx-text-muted));
  margin-bottom: 6px;
}
.plan-tip-row {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.plan-tip-actions {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 8px;
  flex-wrap: wrap;
}
.plan-btn-secondary,
.plan-btn-danger,
.plan-btn-primary {
  padding: 6px 14px;
  border-radius: 8px;
  font-size: var(--lx-font-size-md, 13px);
  font-weight: 500;
  cursor: pointer;
  transition: background-color 150ms ease, opacity 150ms ease;
}
.plan-btn-secondary {
  border: 1px solid var(--file-line, var(--lx-border-subtle));
  background: transparent;
  color: inherit;
}
.plan-btn-secondary:hover:not(:disabled) {
  background: var(--file-tab, var(--lx-surface-sunken));
}
.plan-btn-danger {
  border: 1px solid color-mix(in srgb, var(--lx-danger) 35%, transparent);
  background: transparent;
  color: var(--lx-danger);
}
.plan-btn-danger:hover:not(:disabled) {
  background: color-mix(in srgb, var(--lx-danger) 8%, transparent);
}
.plan-btn-primary {
  border: 0;
  background: var(--lx-accent);
  color: var(--lx-text-on-accent);
}
.plan-btn-primary:hover:not(:disabled) {
  background: var(--lx-accent-hover);
}
button:disabled {
  opacity: 0.45;
  cursor: default;
}
</style>
