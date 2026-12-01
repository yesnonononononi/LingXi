<script setup lang="ts">
import {computed, inject, ref, useId, watch} from 'vue';
import type {GroupedPromptCardEntry, PromptCardEntry} from '../../utils/promptCardGroups';
import {groupChoiceQuestions, isPendingCardEntry} from '../../utils/promptCardGroups';
import type {PromptCardData, ToolCallTrace} from '../../types/chat';
import {INTERACTION_CARD_SLOTS_KEY} from '../../types/interactionCardSlots';
import {cardDotClass, cardKindIconPath, resolveCardTone} from '../../utils/cardUi';
import {resolveCardStatusLabel} from '../../utils/toolCallCard';
import {t} from '../../i18n';
import PromptCard from './PromptCard.vue';
import ChoiceQuestionGroup from './ChoiceQuestionGroup.vue';
import ApprovalCardGroup from './ApprovalCardGroup.vue';
import SlotOutlet from '../../extensions/slots/SlotOutlet.vue';
import {AgentToolName} from '../../utils/toolNames';

const props = defineProps<{ kind: PromptCardData['kind']; entries: PromptCardEntry[]; toolCalls?: ToolCallTrace[]; sessionId?: string | number; isDark?: boolean; docked?: boolean }>();
const cardSlotOverrides = inject(INTERACTION_CARD_SLOTS_KEY, undefined);
const resolvedChoiceGroup = computed(() => cardSlotOverrides?.choiceGroup ?? ChoiceQuestionGroup);
const GROUP_LABELS = {
  PLAN: { prefix: 'plan-approval', title: 'chat.plan.groupTitle' },
  COMMAND: { prefix: 'command-approval', title: 'chat.approval.groupTitle' },
  FILE_WRITE: { prefix: 'file-approval', title: 'chat.approval.fileGroupTitle' },
  CHOICE: { prefix: 'choice-card', title: 'chat.choice.categoryTitle' },
  UNAVAILABLE: { prefix: 'unavailable-card', title: 'chat.cards.otherTitle' },
} as const;
const testPrefix = computed(() => GROUP_LABELS[props.kind].prefix);
/** 审批类卡片（命令 / 文件改动）：摘要行优先展示「模型声明的意图或目标」。 */
const isApprovalKind = computed(() => props.kind === 'COMMAND' || props.kind === 'FILE_WRITE');
const pendingApprovalEntries = computed(() => isApprovalKind.value ? props.entries.filter(isPendingCardEntry) : []);
const resolvedApprovalEntries = computed(() => isApprovalKind.value ? props.entries.filter(entry => !isPendingCardEntry(entry)) : []);
const foldPendingApprovals = computed(() => isApprovalKind.value && (Boolean(props.docked) || pendingApprovalEntries.value.length > 1));
const approvalDeckKind = computed<'COMMAND' | 'FILE_WRITE'>(() => props.kind === 'FILE_WRITE' ? 'FILE_WRITE' : 'COMMAND');
const dockedApprovalEntries = computed(() => pendingApprovalEntries.value.length ? pendingApprovalEntries.value : props.entries);
const groupTitle = computed(() => t(GROUP_LABELS[props.kind].title));
const listId = useId();
const expanded = ref(false);
const expandedEntries = ref<Record<string, boolean>>({});
const pendingEntries = computed(() => props.entries.filter(isPendingCardEntry));
// 新待决到来必须露出入口；只有「待决清空」这一刻才收起（判据同 InteractionCards，见该处注释）。
watch(() => pendingEntries.value.map(entry => entry.id), (ids, previous) => {
  const previousIds: string[] = previous ?? [];
  if (ids.some(id => !previousIds.includes(id))) expanded.value = true;
  else if (previousIds.length && !ids.length) expanded.value = false;
}, { immediate: true });
// 先保留响应内题序再置顶待处理批次，否则已答题会被挪到末尾，题号与提交批次失去对应。
function isPendingEntry(entry: GroupedPromptCardEntry): boolean {
  return entry.choices?.some(isPendingCardEntry) ?? isPendingCardEntry(entry);
}
const orderedEntries = computed(() => groupChoiceQuestions(props.entries)
  .sort((first, second) => Number(isPendingEntry(second)) - Number(isPendingEntry(first))));
const expectedChoiceCounts = computed(() => {
  const counts = new Map<string, number>();
  for (const call of props.toolCalls ?? []) {
    // 失败调用不会生成待答卡片，不能让同批正常问题永远等待它。
    if (call.toolName !== AgentToolName.RequireChoice || !call.responseId || call.status === 'failed') continue;
    counts.set(call.responseId, (counts.get(call.responseId) ?? 0) + 1);
  }
  return counts;
});
</script>

<template>
  <section class="w-full min-w-0" :data-testid="`${testPrefix}-group`">
    <button
      v-if="!docked"
      type="button"
      class="flex w-full min-w-0 items-center gap-2 rounded-lg px-1 py-2 text-left text-xs transition cursor-pointer"
      :class="isDark ? 'text-lx-tertiary hover:bg-lx-surface-hover' : 'text-lx-tertiary hover:bg-lx-canvas-subtle'"
      :aria-expanded="expanded"
      :aria-controls="listId"
      :data-testid="`${testPrefix}-toggle`"
      @click="expanded = !expanded"
    >
      <svg class="h-3 w-3 shrink-0 transition-transform" :class="expanded ? 'rotate-90' : ''" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true"><path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="m9 5 7 7-7 7" /></svg>
      <svg class="h-3.5 w-3.5 shrink-0" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true"><path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" :d="cardKindIconPath(kind)" /></svg>
      <span class="font-medium">{{ groupTitle }}</span>
      <span class="shrink-0 tabular-nums">{{ t('chat.cards.count', { count: entries.length }) }}</span>
      <span v-if="pendingEntries.length" class="ml-auto shrink-0 rounded-md px-2 py-0.5" :class="isDark ? 'bg-lx-surface-hover text-lx-secondary' : 'bg-lx-surface-sunken text-lx-primary-soft'" role="status">
        {{ t('chat.cards.pending', { count: pendingEntries.length }) }}
      </span>
    </button>
    <div
      v-show="docked || expanded"
      :id="listId"
      role="region"
      :aria-label="groupTitle"
      tabindex="0"
      :class="docked
        ? 'space-y-2.5'
        : ['overflow-y-auto overscroll-contain rounded-xl border px-3 py-1', kind === 'CHOICE' ? 'max-h-[min(36rem,75vh)]' : 'max-h-80', isDark ? 'border-lx-border-subtle bg-lx-canvas/20' : 'border-lx-border/80 bg-lx-canvas-subtle/40']"
      :data-testid="`${testPrefix}-list`"
    >
      <template v-if="foldPendingApprovals">
        <ApprovalCardGroup
          :kind="approvalDeckKind"
          :entries="docked ? dockedApprovalEntries : pendingApprovalEntries"
          :session-id="sessionId"
          :is-dark="isDark"
          :docked="docked"
        />
        <template v-if="!docked">
          <div v-for="entry in resolvedApprovalEntries" :key="entry.id" class="min-w-0" :data-approval-id="entry.card.toolCallId">
            <button
              type="button"
              class="flex w-full min-w-0 items-center gap-2 py-2 text-left text-xs text-lx-tertiary disabled:cursor-default cursor-pointer"
              :disabled="entry.card.pending"
              :aria-expanded="entry.card.pending || !!expandedEntries[entry.id]"
              :title="entry.card.title || entry.card.command || entry.card.path"
              :data-testid="`${testPrefix}-entry-toggle`"
              @click="expandedEntries[entry.id] = !expandedEntries[entry.id]"
            >
              <svg class="h-3 w-3 shrink-0 transition-transform" :class="entry.card.pending || expandedEntries[entry.id] ? 'rotate-90' : ''" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true"><path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="m9 5 7 7-7 7" /></svg>
              <span class="h-1.5 w-1.5 shrink-0 rounded-full" :class="cardDotClass(resolveCardTone(entry.card))"></span>
              <span class="min-w-0 flex-1 truncate">{{ entry.card.intention || entry.card.command || entry.card.path || entry.card.title || groupTitle }}</span>
              <span class="shrink-0 text-lx-fs-sm">{{ resolveCardStatusLabel(entry.card) }}</span>
            </button>
            <PromptCard
              v-if="entry.card.pending || expandedEntries[entry.id]"
              :prompt-card="entry.card"
              :session-id="sessionId"
              :is-dark="isDark"
              :docked="false"
            />
          </div>
        </template>
      </template>
      <template v-else v-for="entry in orderedEntries" :key="entry.id">
        <SlotOutlet
          v-if="entry.choices"
          name="interaction.choiceGroup"
          kind="single"
          :owner="{
            entries: entry.choices,
            responseId: entry.responseId!,
            expectedCount: expectedChoiceCounts.get(entry.responseId!) ?? 0,
            isDark,
            docked,
          }"
        >
          <component :is="resolvedChoiceGroup" :entries="entry.choices" :response-id="entry.responseId!"
            :expected-count="expectedChoiceCounts.get(entry.responseId!) ?? 0" :is-dark="isDark" :docked="docked" />
        </SlotOutlet>
        <div v-else class="min-w-0" :data-approval-id="entry.card.toolCallId">
          <button
            v-if="!(docked && orderedEntries.length === 1)"
            type="button"
            class="flex w-full min-w-0 items-center gap-2 py-2 text-left text-xs text-lx-tertiary disabled:cursor-default cursor-pointer"
            :disabled="entry.card.pending"
            :aria-expanded="entry.card.pending || !!expandedEntries[entry.id]"
            :title="entry.card.title || entry.card.command || entry.card.path"
            :data-testid="`${testPrefix}-entry-toggle`"
            @click="expandedEntries[entry.id] = !expandedEntries[entry.id]"
          >
            <svg class="h-3 w-3 shrink-0 transition-transform" :class="entry.card.pending || expandedEntries[entry.id] ? 'rotate-90' : ''" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true"><path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="m9 5 7 7-7 7" /></svg>
            <span class="h-1.5 w-1.5 shrink-0 rounded-full" :class="cardDotClass(resolveCardTone(entry.card))"></span>
            <span class="min-w-0 flex-1 truncate">{{ isApprovalKind ? (entry.card.intention || entry.card.command || entry.card.path || entry.card.title || groupTitle) : (entry.card.title || entry.card.content || groupTitle) }}</span>
            <span class="shrink-0 text-lx-fs-sm">{{ resolveCardStatusLabel(entry.card) }}</span>
          </button>
          <PromptCard
            v-if="entry.card.pending || expandedEntries[entry.id]"
            :prompt-card="entry.card"
            :session-id="sessionId"
            :is-dark="isDark"
            :docked="docked && orderedEntries.length === 1"
          />
        </div>
      </template>
    </div>
  </section>
</template>
