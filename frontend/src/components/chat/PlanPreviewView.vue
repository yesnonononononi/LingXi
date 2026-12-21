<script setup lang="ts">
import {computed, inject, ref} from 'vue';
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

const isPending = computed(() => canDecideCard(props.tab.promptCard, 'APPROVE'));
const planBody = computed(() => props.tab.promptCard.content || '');
const planTitle = computed(() => props.tab.promptCard.title || props.tab.title || t('chat.plan.defaultTitle'));
const outcome = computed(() => String(props.tab.promptCard.outcome ?? '').trim().toUpperCase());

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

const handleInsertTip = () => {
  const trimmed = tipText.value.trim();
  if (!trimmed) return;
  emit('insertTip', trimmed);
};

const decide = async (approved: boolean) => {
  if (isSubmitting.value || !isPending.value) return;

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
              :disabled="isSubmitting"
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
