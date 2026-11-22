<script setup lang="ts">
import {computed, inject, nextTick, ref} from 'vue';
import type {PromptCardData} from '../../types/chat';
import {DECIDE_TOOL_CALL_KEY} from '../../types/toolDecision';
import {
  CARD_BODY_CLASS,
  CARD_ERROR_TEXT_CLASS,
  CARD_SHELL_CLASS,
  type CardTone,
  cardToneClass
} from '../../utils/cardUi';
import {canDecideCard} from '../../utils/toolCallCard';
import CardHeader from './CardHeader.vue';
import CardActionButton from './CardActionButton.vue';
import CollapseTransition from '../common/CollapseTransition.vue';
import {useI18n} from '../../i18n';

const props = defineProps<{
  /** 统一卡片数据（CHOICE 澄清提问） */
  promptCard: PromptCardData;
  /** 卡片所属会话；决策接口据此定位（缺省时回落到 promptCard.conversationId） */
  sessionId?: string | number;
  isDark?: boolean;
  docked?: boolean;
}>();

const { t } = useI18n();

/**
 * 由视图层注入的决策提交：走 JSON 回执，**不再消费请求级流**。
 * 与 PlanCard 复用同一个宿主能力——require_choice 与 plan 走同一条恢复链路。
 */
const decideToolCall = inject(DECIDE_TOOL_CALL_KEY, null);

/** 是否最小化/折叠 */
const isCollapsed = ref(false);
const isDismissed = ref(false);

// 选项与输入状态
const selectedIndex = ref<number | null>(null);
const customInput = ref('');
const isCustomSelected = ref(false);
const isSubmitting = ref(false);
const errorMsg = ref('');
const inputRef = ref<HTMLInputElement | null>(null);

const questionText = computed(() => props.promptCard.content || props.promptCard.title || t('chat.choice.defaultQuestion'));

/** 候选项：后端 options 为空数组时只保留自由输入，不伪造“方案 N”占位 */
const options = computed<string[]>(() =>
  (props.promptCard.options || []).map(item => String(item ?? '').trim()).filter(Boolean)
);

/**
 * 是否可操作：**叠加权威 `pending`**（= type==='PROMISE' && status==='pending'），
 * 再要求后端动作集合含 ANSWER。只判 allowedActions 会被「已决但残留动作」的脏数据骗过。
 */
const isPending = computed(() => canDecideCard(props.promptCard, 'ANSWER'));
const isResolved = computed(() => !isPending.value);
const resolvedAnswer = computed(() => props.promptCard.answer || '');

/** 结论：raw_output.outcome（ANSWERED / ...）；缺失 = 状态未知，不得默认成功 */
const outcome = computed(() => String(props.promptCard.outcome ?? '').trim().toUpperCase());
const isUnknownOutcome = computed(() => isResolved.value && !outcome.value);

/** header 状态点语义色：未决=待答，已决=已答/未知 */
const headerTone = computed<CardTone>(() => {
  if (!isResolved.value) return 'pending';
  return isUnknownOutcome.value ? 'unknown' : 'approved';
});

// 选择预设选项
const selectChoice = (idx: number) => {
  if (isResolved.value) return;
  selectedIndex.value = idx;
  isCustomSelected.value = false;
  errorMsg.value = '';
};

// 点击「自定义答案」整行 → 选中并聚焦输入框（避免用户需二次点击）
const selectCustom = () => {
  if (isResolved.value) return;
  isCustomSelected.value = true;
  selectedIndex.value = null;
  errorMsg.value = '';
  void nextTick(() => inputRef.value?.focus());
};

// 输入框自身获得焦点时同步选中态
const onCustomFocus = () => {
  if (isResolved.value) return;
  isCustomSelected.value = true;
  selectedIndex.value = null;
  errorMsg.value = '';
};

// 当前是否有有效选中
const canSubmit = computed(() => {
  if (isResolved.value || isSubmitting.value) return false;
  if (isCustomSelected.value) return customInput.value.trim().length > 0;
  return selectedIndex.value !== null;
});

/** 提交按钮禁用原因（明确提示，避免「点了没反应」） */
const disabledReason = computed(() => {
  if (isResolved.value || isSubmitting.value) return '';
  return canSubmit.value ? '' : t('chat.choice.disabledReason');
});

/**
 * 提交选中的答案。
 *
 * 决策走 /tool-call/decisions，动作为 ANSWER：澄清提问里「给出回答」就是回答本身。
 * 回答原文作为 text 落进上下文，结论记为 ANSWERED。
 */
const submit = async (answer: string) => {
  const conversationId = props.promptCard.conversationId
    ?? (props.sessionId != null && props.sessionId !== '' ? String(props.sessionId) : '');
    if (!conversationId) {
    errorMsg.value = t('chat.choice.missingConversation');
    return;
  }
  const toolCallId = props.promptCard.toolCallId;
  if (!toolCallId) {
    errorMsg.value = t('chat.choice.missingToolCallId');
    return;
  }
  if (!decideToolCall) {
    errorMsg.value = t('chat.choice.noDecisionChannel');
    return;
  }

  isSubmitting.value = true;
  errorMsg.value = '';
  try {
    await decideToolCall({
      conversationId: String(conversationId),
      toolCallId: String(toolCallId),
      action: 'ANSWER',
      text: answer,
      expectedVersion: props.promptCard.version ?? null
    });
  } catch (err: any) {
    errorMsg.value = err?.message || t('chat.choice.submitFailed');
  } finally {
    isSubmitting.value = false;
  }
};

const handleSubmit = () => {
  if (!canSubmit.value) return;
  let answer = '';
  if (isCustomSelected.value) {
    answer = customInput.value.trim();
  } else if (selectedIndex.value !== null) {
    answer = options.value[selectedIndex.value] ?? '';
  }
  if (!answer) return;
  void submit(answer);
};
</script>

<template>
  <div
    v-if="!isDismissed"
    :class="docked
      ? 'w-full'
      : [CARD_SHELL_CLASS, isDark ? 'bg-lx-canvas border-lx-border-subtle' : 'bg-lx-surface border-lx-border/90']"
  >
    <div :class="docked ? 'py-1 space-y-3' : CARD_BODY_CLASS">
      <!-- 1. 统一 header：状态点 + 类型标签；右侧折叠/关闭（关闭仅在已决态出现） -->
      <CardHeader :tone="headerTone" :type-label="t('chat.choice.typeLabel')" :is-dark="isDark">
        <template #actions>
          <!-- ★ 待决策态不得移除操作入口：折叠 / 关闭均只在已决态出现 -->
          <button
            v-if="isResolved"
            type="button"
            @click="isCollapsed = !isCollapsed"
            class="p-1 text-lx-muted hover:text-lx-tertiary transition rounded-md cursor-pointer focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-lx-border/50"
                        :title="isCollapsed ? t('common.expand') : t('common.collapse')"
                        :aria-label="isCollapsed ? t('chat.approval.expandCard') : t('chat.approval.collapseCard')"
          >
            <svg :class="['w-4 h-4 transition-transform duration-200', isCollapsed ? '-rotate-90' : '']" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true">
              <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M19 9l-7 7-7-7" />
            </svg>
          </button>
          <!-- ★ 待决策态不得移除操作入口：只有已决态才允许关闭整卡 -->
          <button
            v-if="isResolved"
            type="button"
            @click="isDismissed = true"
            class="p-1 text-lx-muted hover:text-lx-tertiary transition rounded-md cursor-pointer focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-lx-border/50"
                        :title="t('common.close')"
            :aria-label="t('chat.approval.closeCard')"
          >
            <svg class="w-4 h-4" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true">
              <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M6 18L18 6M6 6l12 12" />
            </svg>
          </button>
        </template>
      </CardHeader>

      <!-- 2. 卡片主要内容 -->
      <CollapseTransition>
        <div v-if="!isCollapsed">
          <div class="space-y-3.5">

            <!-- 问题正文按纯文本渲染并套固定上限滚动框：保留后端 \n 换行，同时防止超长题干撑爆卡片。 -->
            <div class="scrollbar-thin max-h-[160px] overflow-y-auto pr-1">
              <h3 :class="['text-[13.5px] sm:text-base font-semibold leading-relaxed whitespace-pre-wrap break-words', isDark ? 'text-lx-primary-soft' : 'text-lx-primary']">
                {{ questionText }}
              </h3>
            </div>

            <!-- 已决断提示状态 -->
            <div
              v-if="isResolved"
              :class="['flex items-center gap-2 py-2 px-3 rounded-xl text-xs font-medium', cardToneClass(headerTone, isDark)]"
            >
              <svg v-if="!isUnknownOutcome" class="w-4 h-4 flex-shrink-0" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true">
                <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M5 13l4 4L19 7" />
              </svg>
              <svg v-else class="w-4 h-4 flex-shrink-0" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true">
                <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M12 8v4m0 4h.01M21 12a9 9 0 11-18 0 9 9 0 0118 0z" />
              </svg>
                            <span v-if="isUnknownOutcome">{{ promptCard.status === 'preparing' ? t('chat.approval.preparing') : promptCard.unavailableReason || t('chat.choice.unknownOutcome') }}</span>
              <span v-else>{{ t('chat.choice.confirmedDecision') }}<span class="font-semibold">{{ resolvedAnswer }}</span></span>
            </div>

            <div v-if="!isResolved" class="space-y-2">
              <!-- 候选项列表（options 为空时整块不渲染） -->
              <div
                v-for="(item, idx) in options"
                :key="idx"
                @click="selectChoice(idx)"
                :class="[
                  'flex items-start sm:items-center gap-2.5 p-2.5 rounded-xl border transition-all cursor-pointer select-none group',
                  selectedIndex === idx
                    ? (isDark ? 'bg-lx-surface-hover border-lx-border-subtle' : 'bg-lx-surface/[0.03] border-lx-border-strong ring-1 ring-lx-border-strong/10')
                    : (isDark ? 'border-lx-border-subtle bg-lx-surface hover:bg-lx-surface-hover hover:border-lx-border-strong' : 'border-lx-border/75 bg-lx-surface hover:bg-lx-canvas-subtle/70 hover:border-lx-border-strong')
                ]"
              >
                <div
                  :class="[
                    'w-6 h-6 rounded-md flex items-center justify-center text-xs font-semibold flex-shrink-0 transition-colors mt-0.5 sm:mt-0',
                    selectedIndex === idx
                      ? (isDark ? 'bg-lx-surface text-lx-primary' : 'bg-lx-surface text-lx-primary')
                      : (isDark ? 'bg-lx-surface-hover text-lx-muted group-hover:text-lx-secondary' : 'bg-lx-surface-sunken text-lx-muted group-hover:text-lx-primary-soft')
                  ]"
                >
                  {{ idx + 1 }}
                </div>

                <div class="flex flex-wrap items-baseline gap-x-2 gap-y-0.5 flex-1 min-w-0">
                  <span :class="['text-[13.5px] font-semibold transition-colors whitespace-pre-wrap break-words', isDark ? 'text-lx-primary-soft' : 'text-lx-primary']">
                    {{ item }}
                  </span>
                </div>
              </div>

              <!-- 自定义答案输入行（整行点击即选中并聚焦） -->
              <div
                @click="selectCustom"
                :class="[
                  'flex items-center gap-3 p-2.5 rounded-xl border transition-all cursor-text',
                  isCustomSelected
                    ? (isDark ? 'bg-lx-surface-hover border-lx-border-subtle' : 'bg-lx-surface/[0.03] border-lx-border-strong ring-1 ring-lx-border-strong/10')
                    : (isDark ? 'border-lx-border-subtle bg-lx-surface hover:bg-lx-surface-hover hover:border-lx-border-strong' : 'border-lx-border/75 bg-lx-surface hover:bg-lx-canvas-subtle/70 hover:border-lx-border-strong')
                ]"
              >
                <div
                  :class="[
                    'w-6 h-6 rounded-md flex items-center justify-center flex-shrink-0 transition-colors',
                    isCustomSelected
                      ? (isDark ? 'bg-lx-surface text-lx-primary' : 'bg-lx-surface text-lx-primary')
                      : (isDark ? 'bg-lx-surface-hover text-lx-faint' : 'bg-lx-surface-sunken text-lx-muted')
                  ]"
                >
                  <svg class="w-3.5 h-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true">
                    <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M15.232 5.232l3.536 3.536m-2.036-5.036a2.5 2.5 0 113.536 3.536L6.5 21.036H3v-3.572L16.732 3.732z" />
                  </svg>
                </div>

                <input
                  ref="inputRef"
                  v-model="customInput"
                  @focus="onCustomFocus"
                  @keydown.enter.prevent="handleSubmit"
                  type="text"
                  :placeholder="t('chat.choice.customAnswerPlaceholder')"
                  :class="[
                    'w-full text-lx-fs-lg bg-transparent outline-none placeholder:text-lx-muted',
                    'text-lx-primary-soft'
                  ]"
                />
              </div>
            </div>

            <div v-if="errorMsg" :class="['text-xs py-1', CARD_ERROR_TEXT_CLASS]">
              {{ errorMsg }}
            </div>

            <!-- 3. 底部操作工具栏 -->
            <div v-if="!isResolved" class="pt-2 flex items-center justify-between gap-3 select-none">
              <span class="text-lx-fs-sm text-lx-muted">{{ disabledReason }}</span>
              <CardActionButton
                tone="neutral"
                :loading="isSubmitting"
                :disabled="!canSubmit"
                :is-dark="isDark"
                @click="handleSubmit"
              >
                <template #icon>
                  <svg class="w-3.5 h-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true">
                    <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M5 13l4 4L19 7" />
                  </svg>
                </template>
                                {{ t('chat.choice.submitAnswer') }}
              </CardActionButton>
            </div>
          </div>
        </div>
      </CollapseTransition>
    </div>
  </div>
</template>
