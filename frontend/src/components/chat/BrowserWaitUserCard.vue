<script setup lang="ts">
import {computed, inject, ref} from 'vue';
import type {PromptCardData} from '../../types/chat';
import {DECIDE_TOOL_CALL_KEY} from '../../types/toolDecision';
import {PROJECT_PAGE_PREVIEW_KEY} from '../../types/projectPagePreview';
import {APPROVE_ACTION, normalizeOutcome, resolveApprovalState} from '../../utils/approvalOutcome';
import {canDecideCard} from '../../utils/toolCallCard';
import {CARD_SURFACE_SHELL_CLASS, type CardTone, cardToneClass} from '../../utils/cardUi';
import {formatBrowserWaitUserDecisionText} from '../../views/chat/browserOverlaySync';
import {useI18n} from '../../i18n';
import {toast} from '../../composables/useToast';

const props = defineProps<{
  promptCard: PromptCardData;
  sessionId?: string | number;
  isDark?: boolean;
  docked?: boolean;
}>();

const { t } = useI18n();
const decideToolCall = inject(DECIDE_TOOL_CALL_KEY, null);
const pagePreview = inject(PROJECT_PAGE_PREVIEW_KEY, null);

const note = ref('');
const isSubmitting = ref(false);
const submittingAction = ref<'approve' | 'reject' | null>(null);

const instructionText = computed(() => props.promptCard.content || props.promptCard.title || '');
const canApprove = computed(() => canDecideCard(props.promptCard, APPROVE_ACTION));
const canReject = computed(() => canDecideCard(props.promptCard, 'REJECT'));
const isUnavailable = computed(() => props.promptCard.unavailable === true);
const isUnresolved = computed(() => props.promptCard.pending === true || props.promptCard.status === 'preparing');
const outcome = computed(() => normalizeOutcome(props.promptCard.outcome));
const isResolved = computed(() => isUnavailable.value || !isUnresolved.value);

const resolvedStatus = computed(() => {
  if (isUnavailable.value) return null;
  return resolveApprovalState(outcome.value, !isResolved.value);
});

const headerTone = computed<CardTone>(() => {
  if (!isResolved.value) return 'pending';
  if (resolvedStatus.value === 'approved') return 'approved';
  if (resolvedStatus.value === 'rejected') return 'rejected';
  return 'unknown';
});

const submit = async (approved: boolean) => {
  const allowed = approved ? canApprove.value : canReject.value;
  if (isSubmitting.value || isResolved.value || !allowed) return;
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
    const activeTab = pagePreview?.activeTab.value;
    const text = formatBrowserWaitUserDecisionText({
      approved,
      note: note.value,
      tabId: activeTab?.id,
      url: activeTab?.url,
      title: activeTab?.title,
    });
    await decideToolCall({
      conversationId: String(conversationId),
      toolCallId: String(toolCallId),
      action: approved ? 'APPROVE' : 'REJECT',
      text,
      expectedVersion: props.promptCard.version ?? null,
    });
  } catch (err: any) {
    toast(err?.message || t('chat.approval.submitFailed'), 'danger');
  } finally {
    isSubmitting.value = false;
    submittingAction.value = null;
  }
};
</script>

<template>
  <div
    :class="[
      docked ? 'w-full rounded-2xl bg-lx-canvas shadow-lx-2 transition-colors' : CARD_SURFACE_SHELL_CLASS,
      'border',
      isDark ? 'border-lx-border-subtle' : 'border-lx-border/90'
    ]"
  >
    <div class="px-4 py-3.5 space-y-2.5">
      <div v-if="instructionText" class="text-[13px] font-semibold leading-snug text-lx-primary break-words">
        {{ instructionText }}
      </div>

      <div
        v-if="isResolved"
        :class="['flex items-center gap-2 rounded-xl px-3 py-2 text-xs font-medium select-none', cardToneClass(headerTone, isDark)]"
      >
        <span>{{
          isUnavailable
            ? t('chat.approval.resolvedUnavailable')
            : resolvedStatus === 'approved'
              ? t('chat.approval.browserWaitCompleted')
              : resolvedStatus === 'rejected'
                ? t('chat.approval.browserWaitCancelled')
                : promptCard.status === 'preparing'
                  ? t('chat.approval.preparing')
                  : promptCard.unavailableReason || t('chat.approval.statusUnknown')
        }}</span>
      </div>

      <div v-if="!isResolved" class="flex items-center gap-2">
        <input
          v-model="note"
          type="text"
          :disabled="isSubmitting || !canApprove"
          :placeholder="canApprove ? t('chat.approval.browserWaitPlaceholder') : (promptCard.unavailableReason || t('chat.approval.preparing'))"
          class="flex-1 min-w-0 h-8 px-2.5 rounded-lg border text-xs bg-lx-field-bg text-lx-primary placeholder:text-lx-muted border-lx-border focus:outline-none focus:border-lx-border-strong disabled:opacity-60"
          @keydown.enter.prevent="submit(true)"
        />
        <button
          type="button"
          :disabled="isSubmitting || !canReject"
          class="inline-flex min-h-8 items-center justify-center rounded-lg px-2.5 py-1 text-xs font-medium text-lx-tertiary transition hover:bg-lx-danger-soft/70 hover:text-lx-danger cursor-pointer disabled:cursor-not-allowed disabled:opacity-50"
          @click="submit(false)"
        >
          {{ t('chat.approval.browserWaitCancelAction') }}
        </button>
        <button
          type="button"
          :disabled="isSubmitting || !canApprove"
          class="inline-flex min-h-8 items-center justify-center rounded-lg bg-lx-accent px-3.5 py-1 text-xs font-medium text-lx-on-accent transition hover:bg-lx-accent-hover cursor-pointer disabled:cursor-not-allowed disabled:opacity-50"
          @click="submit(true)"
        >
          {{ t('chat.approval.browserWaitCompleteAction') }}
        </button>
      </div>
    </div>
  </div>
</template>
