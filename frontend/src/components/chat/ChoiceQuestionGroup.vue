<script setup lang="ts">
import {computed, inject, nextTick, reactive, ref, watch} from 'vue';
import type {PromptCardEntry} from '../../utils/promptCardGroups';
import {ANSWER_CHOICES_KEY, type ChoiceAnswersPayload} from '../../types/toolDecision';
import {buildCardSummary, canDecideCard, resolveCardStatusLabel} from '../../utils/toolCallCard';
import {createLocalId} from '../../utils/ids';
import {nextUnansweredIndex, resolveActiveChoiceId} from '../../utils/choiceNavigation';
import {
  CARD_ERROR_TEXT_CLASS,
  CARD_SHELL_CLASS,
  cardDotClass,
  cardKindIconPath,
  resolveCardTone
} from '../../utils/cardUi';
import {useI18n} from '../../i18n';
import CardActionButton from './CardActionButton.vue';
import MarkdownRenderer from './MarkdownRenderer.vue';

const props = defineProps<{ entries: PromptCardEntry[]; responseId: string; expectedCount: number; isDark?: boolean; docked?: boolean }>();
const { t } = useI18n();
const answerChoices = inject(ANSWER_CHOICES_KEY, null);
interface Draft { version?: string; selected: number | null; custom: string; useCustom: boolean }
const drafts = reactive<Record<string, Draft>>({});
const activeId = ref('');
const userNavigated = ref(false);
let lastSignature = '';
const submitting = ref(false);
const error = ref('');
const retry = ref<{ signature: string; payload: ChoiceAnswersPayload } | null>(null);
const expanded = ref(false);
const customInput = ref<HTMLTextAreaElement | null>(null);

watch(() => props.entries, entries => {
  for (const { card } of entries) {
    if (!drafts[card.toolCallId] || drafts[card.toolCallId]!.version !== card.version) {
      drafts[card.toolCallId] = { version: card.version, selected: null, custom: '', useCustom: false };
    }
  }
  const signature = entries.map(entry => `${entry.card.toolCallId}:${entry.card.status === 'completed'}`).join(',');
  if (signature !== lastSignature) {
    lastSignature = signature;
    userNavigated.value = false;
  }
  // 并发拉卡乱序到达、块顺序补齐或卡片结项时，重新对齐到第一道未决题。
  activeId.value = resolveActiveChoiceId(
    entries.map(entry => ({
      id: entry.card.toolCallId,
      answered: isAnswered(entry),
      completed: entry.card.status === 'completed',
      editingCustom: Boolean(drafts[entry.card.toolCallId]?.useCustom)
    })),
    activeId.value,
    userNavigated.value
  );
}, { immediate: true, deep: true });

const active = computed(() => props.entries.find(entry => entry.card.toolCallId === activeId.value)?.card);
const draft = computed(() => drafts[activeId.value]);
const activeIndex = computed(() => props.entries.findIndex(entry => entry.card.toolCallId === activeId.value));
const pending = computed(() => props.entries.filter(entry => entry.card.status !== 'completed'));
const total = computed(() => Math.max(props.expectedCount, props.entries.length));
const ready = computed(() => props.entries.length === total.value && pending.value.every(entry =>
  canDecideCard(entry.card, 'ANSWER') && !!entry.card.version));
function answer(entry: PromptCardEntry): string {
  const value = drafts[entry.card.toolCallId];
  if (!value) return '';
  return value.useCustom ? value.custom : value.selected === null ? '' : entry.card.options?.[value.selected] ?? '';
}
const answered = computed(() => props.entries.filter(isAnswered).length);

/**
 * 单题是否「已经有答案」：后端已决（completed）或本地草稿已填。
 *
 * <p>落点与进位都以它为准——**草稿也算答**，否则用户选完第一题、还没提交，
 * 组件就会把这道题当成"没答过"而反复把人送回来。</p>
 */
function isAnswered(entry: PromptCardEntry): boolean {
  return entry.card.status === 'completed' || answer(entry).trim().length > 0;
}

/** 逐题作答状态，顺序与 entries 一致，喂给纯函数状态机。 */
const answeredStates = computed(() => props.entries.map(isAnswered));
const canSubmit = computed(() => ready.value && pending.value.length > 0 && answered.value === total.value && !submitting.value);
const editable = computed(() => !!active.value && canDecideCard(active.value, 'ANSWER') && !submitting.value);
/** 题干占用标题位：优先正文，其次标题，全缺时回落分组名。 */
const questionText = computed(() => active.value?.content || active.value?.title || t('chat.choice.groupTitle'));
/** 当整段文本不含真实换行但含字面量 \n 时还原换行，确保代码块等 Markdown 语法正确解析。 */
const normalizedQuestionText = computed(() =>
  !questionText.value.includes('\n') && questionText.value.includes('\\n')
    ? questionText.value.replace(/\\n/g, '\n')
    : questionText.value
);
/** 无选项时（纯自由回答）不留固定滚动区，否则是一整块空白。 */
const scrollable = computed(() => (active.value?.options?.length ?? 0) > 0);
/** 缺题或仍待作答时，不能把唯一作答入口收进摘要。 */
const closable = computed(() => props.entries.length === total.value && pending.value.length === 0);
const summary = computed(() => props.entries.length === 1
  ? buildCardSummary(props.entries[0]!.card)
  : t('chat.choice.completedSummary', { count: props.entries.length }));
const summaryTone = computed(() => {
  const tones = props.entries.map(entry => resolveCardTone(entry.card));
  return tones.every(tone => tone === tones[0]) ? (tones[0] ?? 'unknown') : 'unknown';
});
// 新问题必须露出作答入口；全部已决后收成摘要，历史重进也沿用同一规则。
watch(closable, () => { expanded.value = false; });

function navigate(offset: number) {
  const next = props.entries[activeIndex.value + offset];
  if (next) {
    userNavigated.value = true;
    activeId.value = next.card.toolCallId;
  }
}

function selectOption(index: number) {
  if (!draft.value || !editable.value) return;
  draft.value.selected = index;
  draft.value.useCustom = false;
  // 单选即进位：一题一答的顺序最省事，省掉再点「下一题」这一手。
  // 去哪个由状态机算：后面第一道还没答的题；后面都答过了（或本来就是末题）就不动，
  // 否则用户以为还有题没答。
  // 「其他补充」不走这里——打字时把人送到下一题是灾难。
  const target = nextUnansweredIndex(answeredStates.value, activeIndex.value);
  if (target > -1) activeId.value = props.entries[target]!.card.toolCallId;
}

/** 点「其他补充」整行即可输入：不弹第二块输入框，光标直接落到行内。 */
function activateCustom() {
  if (!draft.value || !editable.value) return;
  draft.value.useCustom = true;
  draft.value.selected = null;
  void nextTick(() => customInput.value?.focus());
}

async function submit() {
  if (!canSubmit.value) return;
  if (!answerChoices) { error.value = t('chat.choice.noDecisionChannel'); return; }
  const conversationId = props.entries[0]?.card.conversationId;
  if (!conversationId) { error.value = t('chat.choice.missingConversation'); return; }
  const content = {
    conversationId, responseId: props.responseId,
    answers: pending.value.map(entry => ({ toolCallId: entry.card.toolCallId,
      expectedVersion: entry.card.version!, text: answer(entry) }))
  };
  const signature = JSON.stringify(content);
  if (retry.value?.signature !== signature) {
    retry.value = { signature, payload: { ...content, commandId: createLocalId('choice') } };
  }
  submitting.value = true;
  error.value = '';
  try { await answerChoices(retry.value!.payload); }
  catch (failure) { error.value = failure instanceof Error ? failure.message : t('chat.choice.submitFailed'); }
  finally { submitting.value = false; }
}
</script>

<template>
  <div class="w-full min-w-0">
    <button v-if="closable" type="button" :aria-expanded="expanded"
      class="flex w-full min-w-0 items-center gap-1.5 py-1 text-left text-xs transition cursor-pointer"
      :class="isDark ? 'text-lx-tertiary hover:text-lx-primary-soft' : 'text-lx-tertiary hover:text-lx-primary'"
      data-testid="choice-summary-toggle" @click="expanded = !expanded">
      <svg class="h-3 w-3 shrink-0 transition-transform" :class="expanded ? 'rotate-90' : ''" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true"><path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="m9 5 7 7-7 7" /></svg>
      <span class="h-1.5 w-1.5 shrink-0 rounded-full" :class="cardDotClass(summaryTone)"></span>
      <svg class="h-3.5 w-3.5 shrink-0 text-lx-muted" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true"><path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" :d="cardKindIconPath('CHOICE')" /></svg>
      <span class="truncate">{{ summary }}</span>
    </button>
  <section v-if="!closable || expanded"
    :class="docked
      ? 'w-full min-w-0'
      : [CARD_SHELL_CLASS, 'w-full min-w-0 overflow-hidden', isDark ? 'bg-lx-canvas border-lx-border-subtle' : 'bg-lx-surface border-lx-border/90']"
    data-testid="choice-question-group">
    <header class="flex items-start justify-between gap-3 pb-2.5" :class="docked ? 'px-0.5 pt-1' : 'px-4 pt-3'">
      <!-- 限高滚动框 + Markdown 渲染：短题自适应无空白，长题与代码块超出上限后内部滚动。 -->
      <div
        class="scrollbar-thin max-h-[160px] min-w-0 flex-1 overflow-y-auto pr-1 text-sm leading-relaxed [&_.markdown-body>*:first-child]:mt-0 [&_.markdown-body>*:last-child]:mb-0"
        :class="isDark ? 'text-lx-primary-soft' : 'text-lx-primary'"
        data-testid="choice-question"
      >
        <MarkdownRenderer :content="normalizedQuestionText" :is-dark="isDark" :streaming="false" />
      </div>
      <div class="flex shrink-0 items-center gap-0.5">
        <template v-if="entries.length > 1">
          <button type="button" :disabled="activeIndex <= 0" :aria-label="t('chat.choice.previous')"
            class="rounded-md p-1 transition disabled:opacity-30 disabled:hover:bg-transparent cursor-pointer disabled:cursor-default"
            :class="isDark ? 'text-lx-faint hover:bg-lx-surface-hover hover:text-lx-primary' : 'text-lx-faint hover:bg-lx-surface-sunken hover:text-lx-secondary'"
            data-testid="choice-previous" @click="navigate(-1)">
            <svg class="h-3.5 w-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true"><path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="m15 5-7 7 7 7" /></svg>
          </button>
          <span class="min-w-8 text-center text-xs tabular-nums" :class="isDark ? 'text-lx-muted' : 'text-lx-faint'" role="status">{{ activeIndex + 1 }} / {{ total }}</span>
          <button type="button" :disabled="activeIndex >= entries.length - 1" :aria-label="t('chat.choice.next')"
            class="rounded-md p-1 transition disabled:opacity-30 disabled:hover:bg-transparent cursor-pointer disabled:cursor-default"
            :class="isDark ? 'text-lx-faint hover:bg-lx-surface-hover hover:text-lx-primary' : 'text-lx-faint hover:bg-lx-surface-sunken hover:text-lx-secondary'"
            data-testid="choice-next" @click="navigate(1)">
            <svg class="h-3.5 w-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true"><path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="m9 5 7 7-7 7" /></svg>
          </button>
        </template>
        <button v-if="closable" type="button" :title="t('common.close')" :aria-label="t('common.close')"
          class="ml-1 rounded-md p-1 transition cursor-pointer"
          :class="isDark ? 'text-lx-faint hover:bg-lx-surface-hover hover:text-lx-primary' : 'text-lx-faint hover:bg-lx-surface-sunken hover:text-lx-secondary'"
          data-testid="choice-dismiss" @click="expanded = false">
          <svg class="h-3.5 w-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true"><path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M6 18 18 6M6 6l12 12" /></svg>
        </button>
      </div>
    </header>
    <div v-if="active && draft" :id="`question-${active.toolCallId}`" :class="docked ? 'pb-3' : 'px-4 pb-3'">
      <div v-if="active.status === 'completed'" class="whitespace-pre-wrap break-words text-sm" :class="isDark ? 'text-lx-muted' : 'text-lx-faint'" data-testid="choice-confirmed-answer">
        <template v-if="active.outcome === 'ANSWERED'">{{ t('chat.choice.confirmedDecision') }}{{ active.answer }}</template>
        <template v-else>{{ resolveCardStatusLabel(active) }}</template>
      </div>
      <template v-else>
        <!-- 选项框固定高度：选项再多也只滚动，不撑爆卡片 -->
        <div class="scrollbar-thin -mr-1 space-y-1.5 pr-1" :class="scrollable ? 'h-[200px] overflow-y-auto' : ''" role="radiogroup" :aria-label="active.title">
          <button v-for="(option, index) in active.options || []" :key="index" type="button" role="radio"
            :aria-checked="!draft.useCustom && draft.selected === index" :disabled="!editable"
            class="group flex w-full items-center gap-3 rounded-xl border px-3 py-2 text-left text-sm transition disabled:opacity-60 cursor-pointer disabled:cursor-default"
            :class="!draft.useCustom && draft.selected === index
              ? (isDark ? 'border-lx-border-subtle bg-lx-surface-hover' : 'border-lx-border-strong bg-lx-surface/[0.03] ring-1 ring-lx-border-strong/10')
              : (isDark ? 'border-lx-border-subtle bg-lx-surface hover:border-lx-border-strong hover:bg-lx-surface-hover' : 'border-lx-border/75 bg-lx-surface hover:border-lx-border-strong hover:bg-lx-canvas-subtle/70')"
            :data-choice-option="index" @click="selectOption(index)">
            <span class="flex h-5 w-5 shrink-0 items-center justify-center rounded-md text-lx-fs-sm font-semibold tabular-nums transition-colors"
              :class="!draft.useCustom && draft.selected === index
                ? ('bg-lx-surface text-lx-primary')
                : (isDark ? 'bg-lx-surface-hover text-lx-muted group-hover:text-lx-secondary' : 'bg-lx-surface-sunken text-lx-muted group-hover:text-lx-primary-soft')">{{ index + 1 }}</span>
            <span class="min-w-0 flex-1 whitespace-pre-wrap break-words"
              :class="isDark ? (draft.selected === index && !draft.useCustom ? 'text-lx-primary' : 'text-lx-secondary') : (draft.selected === index && !draft.useCustom ? 'text-lx-primary font-medium' : 'text-lx-primary-soft')">{{ option }}</span>
            <svg class="h-3.5 w-3.5 shrink-0 transition-colors" :class="!draft.useCustom && draft.selected === index ? ('text-lx-primary') : (isDark ? 'text-lx-tertiary' : 'text-lx-faint')"
              fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true"><path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="m9 5 7 7-7 7" /></svg>
          </button>
        </div>
        <!-- 其他补充 = 与选项同形的整行输入：点行即键入，不再另开输入框 -->
        <div class="mt-1.5 flex items-center gap-3 rounded-xl border px-3 py-2 transition"
          :class="draft.useCustom
            ? (isDark ? 'border-lx-border-subtle bg-lx-surface-hover' : 'border-lx-border-strong bg-lx-surface/[0.03] ring-1 ring-lx-border-strong/10')
            : (isDark ? 'border-lx-border-subtle bg-lx-surface hover:border-lx-border-strong hover:bg-lx-surface-hover' : 'border-lx-border/75 bg-lx-surface hover:border-lx-border-strong hover:bg-lx-canvas-subtle/70')"
          role="presentation" data-testid="choice-custom-toggle" @click="activateCustom">
          <span class="flex h-5 w-5 shrink-0 items-center justify-center rounded-md transition-colors"
            :class="draft.useCustom ? ('bg-lx-surface text-lx-primary') : (isDark ? 'bg-lx-surface-hover text-lx-faint' : 'bg-lx-surface-sunken text-lx-muted')">
            <svg class="h-3 w-3" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true"><path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M15.232 5.232l3.536 3.536m-2.036-5.036a2.5 2.5 0 113.536 3.536L6.5 21.036H3v-3.572L16.732 3.732z" /></svg>
          </span>
          <!-- rows=1 + resize-none：外观是输入行，粘贴多行仍原样保留 -->
          <textarea ref="customInput" v-model="draft.custom" :disabled="!editable" rows="1"
            :aria-label="t('chat.choice.customAnswerPlaceholder')" :placeholder="t('chat.choice.customRowLabel')"
            class="h-5 min-w-0 flex-1 resize-none bg-transparent text-sm leading-5 outline-none placeholder:text-lx-muted dark:placeholder:text-lx-faint"
            :class="'text-lx-primary caret-lx-primary'"
            data-testid="choice-custom-input" />
        </div>
      </template>
    </div>
    <footer v-if="pending.length || error" class="space-y-2 border-t py-2.5" :class="[docked ? '' : 'px-4', isDark ? 'border-lx-border-subtle' : 'border-lx-border-faint']">
      <p v-if="error" :class="['text-xs', CARD_ERROR_TEXT_CLASS]" role="alert">{{ error }}</p>
      <div class="flex flex-wrap items-center justify-between gap-3">
        <span class="text-xs" :class="isDark ? 'text-lx-muted' : 'text-lx-faint'">{{ !ready ? t('chat.choice.groupPreparing') : (canSubmit ? t('chat.choice.groupProgress', { answered, total }) : t('chat.choice.groupHint')) }}</span>
        <CardActionButton tone="neutral" :loading="submitting" :disabled="!canSubmit" :is-dark="isDark" data-testid="choice-submit-all" @click="submit">{{ t('chat.choice.submitAll') }}</CardActionButton>
      </div>
    </footer>
  </section>
  </div>
</template>
