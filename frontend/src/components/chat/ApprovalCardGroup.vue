<script setup lang="ts">
import {computed, ref, watch} from 'vue';
import {isPendingCardEntry, type PromptCardEntry} from '../../utils/promptCardGroups';
import {resolveActiveChoiceId} from '../../utils/choiceNavigation';
import {useI18n} from '../../i18n';
import PromptCard from './PromptCard.vue';

/**
 * 批量审批叠卡视图：同批多条审批与 `ChoiceQuestionGroup` 一样按卡片折叠为单卡翻页，
 * 通过 `< 1 / N >` 逐条审阅，避免多张审批卡纵向平铺占满视口。
 */
const props = defineProps<{
  kind: 'COMMAND' | 'FILE_WRITE' | 'BROWSER';
  entries: PromptCardEntry[];
  sessionId?: string | number;
  isDark?: boolean;
  docked?: boolean;
}>();

const { t } = useI18n();

const activeId = ref('');
const userNavigated = ref(false);
let lastSignature = '';

watch(() => props.entries, entries => {
  const signature = entries.map(entry => `${entry.card.toolCallId}:${isPendingCardEntry(entry)}`).join(',');
  if (signature !== lastSignature) {
    lastSignature = signature;
    userNavigated.value = false;
  }
  activeId.value = resolveActiveChoiceId(
    entries.map(entry => ({
      id: entry.card.toolCallId,
      answered: !isPendingCardEntry(entry),
      completed: !isPendingCardEntry(entry),
    })),
    activeId.value,
    userNavigated.value,
  );
}, { immediate: true, deep: true });

const activeIndex = computed(() => {
  const idx = props.entries.findIndex(entry => entry.card.toolCallId === activeId.value);
  return idx >= 0 ? idx : 0;
});

const active = computed(() => props.entries[activeIndex.value] ?? props.entries[0]);

/** 叠卡测试前缀与分组列表同口径（与 InteractionCardGroup 的 GROUP_LABELS 一一对应）。 */
const TEST_PREFIXES: Record<'COMMAND' | 'FILE_WRITE' | 'BROWSER', string> = {
  COMMAND: 'command-approval',
  FILE_WRITE: 'file-approval',
  BROWSER: 'browser-approval',
};
const testPrefix = computed(() => TEST_PREFIXES[props.kind]);

function navigate(offset: number) {
  const next = props.entries[activeIndex.value + offset];
  if (next) {
    userNavigated.value = true;
    activeId.value = next.card.toolCallId;
  }
}
</script>

<template>
  <section class="w-full min-w-0" :data-testid="`${testPrefix}-deck`">
    <div v-if="entries.length > 1" class="flex items-center justify-end gap-0.5 pb-1">
      <button
        type="button"
        :disabled="activeIndex <= 0"
        :aria-label="t('chat.approval.previous')"
        data-testid="approval-previous"
        class="inline-flex min-h-6 min-w-6 items-center justify-center rounded-md p-1 transition disabled:opacity-30 disabled:hover:bg-transparent cursor-pointer disabled:cursor-default focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-lx-border/50"
        :class="isDark ? 'text-lx-faint hover:bg-lx-surface-hover hover:text-lx-primary' : 'text-lx-faint hover:bg-lx-surface-sunken hover:text-lx-secondary'"
        @click="navigate(-1)"
      >
        <svg class="h-3.5 w-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true">
          <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="m15 5-7 7 7 7" />
        </svg>
      </button>
      <span class="min-w-8 text-center text-xs tabular-nums" :class="isDark ? 'text-lx-muted' : 'text-lx-faint'" role="status" data-testid="approval-progress">
        {{ activeIndex + 1 }} / {{ entries.length }}
      </span>
      <button
        type="button"
        :disabled="activeIndex >= entries.length - 1"
        :aria-label="t('chat.approval.next')"
        data-testid="approval-next"
        class="inline-flex min-h-6 min-w-6 items-center justify-center rounded-md p-1 transition disabled:opacity-30 disabled:hover:bg-transparent cursor-pointer disabled:cursor-default focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-lx-border/50"
        :class="isDark ? 'text-lx-faint hover:bg-lx-surface-hover hover:text-lx-primary' : 'text-lx-faint hover:bg-lx-surface-sunken hover:text-lx-secondary'"
        @click="navigate(1)"
      >
        <svg class="h-3.5 w-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true">
          <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="m9 5 7 7-7 7" />
        </svg>
      </button>
    </div>

    <div v-if="active" class="min-w-0" :data-approval-id="active.card.toolCallId">
      <PromptCard
        :key="active.card.toolCallId"
        :prompt-card="active.card"
        :session-id="sessionId"
        :is-dark="isDark"
        :docked="docked"
      />
    </div>
  </section>
</template>
