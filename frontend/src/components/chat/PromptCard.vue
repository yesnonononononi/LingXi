<script setup lang="ts">
import {computed, inject} from 'vue';
import type {PromptCardData} from '../../types/chat';
import {INTERACTION_CARD_SLOTS_KEY} from '../../types/interactionCardSlots';
import {CARD_SHELL_CLASS} from '../../utils/cardUi';
import PlanCard from './PlanCard.vue';
import RequireChoiceCard from './RequireChoiceCard.vue';
import ApprovalCard from './ApprovalCard.vue';
import BrowserWaitUserCard from './BrowserWaitUserCard.vue';
import SlotOutlet from '../../extensions/slots/SlotOutlet.vue';
import {useI18n} from '../../i18n';

const props = defineProps<{
  /** 统一卡片数据（历史与实时同一形状） */
  promptCard: PromptCardData;
  /** 卡片所属会话（缺省时在子卡片内回落到 promptCard.conversationId） */
  sessionId?: string | number;
  isDark?: boolean;
  /** 是否停靠在底部 Dock 容器内（去掉重复外框，融进 Dock 画布） */
  docked?: boolean;
}>();

const { t } = useI18n();

/** 渲染分派依据：content.kind（唯一判别字段）；缺失/非法降级为 UNAVAILABLE */
const kind = computed(() => props.promptCard.kind);
/** tool_call 缺行 / content 解析失败 / kind 非法时的诚实降级 */
const isUnavailable = computed(() => props.promptCard.unavailable === true || kind.value === 'UNAVAILABLE');
/** 扩展包插槽覆盖：缺省字段回落内置默认实现（PlanCard / ApprovalCard）。 */
const slotOverrides = inject(INTERACTION_CARD_SLOTS_KEY, undefined);
const resolvedPlanCard = computed(() => slotOverrides?.planCard ?? PlanCard);
const resolvedApprovalCard = computed(() => slotOverrides?.approvalCard ?? ApprovalCard);
</script>

<template>
  <div
    v-if="isUnavailable"
    :class="[
      CARD_SHELL_CLASS,
      'p-4 text-xs leading-relaxed',
      isDark ? 'bg-lx-panel-surface border-lx-border-strong text-lx-faint' : 'bg-lx-surface border-lx-border/90 text-lx-muted'
    ]"
  >
        {{ t('chat.prompt.unavailable') }}
  </div>

  <SlotOutlet
    v-else-if="kind === 'PLAN'"
    name="interaction.planCard"
    kind="single"
    :owner="{ promptCard, sessionId, isDark, docked }"
  >
    <component
      :is="resolvedPlanCard"
      :prompt-card="promptCard"
      :session-id="sessionId"
      :is-dark="isDark"
    />
  </SlotOutlet>

  <RequireChoiceCard
    v-else-if="kind === 'CHOICE'"
    :prompt-card="promptCard"
    :session-id="sessionId"
    :is-dark="isDark"
    :docked="docked"
  />

  <!-- 只有明确 kind==='COMMAND' 才渲染命令审批卡；绝不用 v-else 回落，避免语义未知的卡片被当成命令审批 -->
  <SlotOutlet
    v-else-if="kind === 'COMMAND'"
    name="interaction.approvalCard"
    kind="single"
    :owner="{ promptCard, sessionId, isDark, docked }"
  >
    <component
      :is="resolvedApprovalCard"
      :prompt-card="promptCard"
      :session-id="sessionId"
      :is-dark="isDark"
      :docked="docked"
    />
  </SlotOutlet>

  <!-- 文件改动审批与命令审批共用同一张审批卡（同一套批准/拒绝语义），正文换成目标路径 -->
  <component
    :is="resolvedApprovalCard"
    v-else-if="kind === 'FILE_WRITE'"
    :prompt-card="promptCard"
    :session-id="sessionId"
    :is-dark="isDark"
    :docked="docked"
  />

  <!-- 浏览器敏感操作审批同形：正文换成待批准的动作与目标，按钮语义不变 -->
  <component
    :is="resolvedApprovalCard"
    v-else-if="kind === 'BROWSER'"
    :prompt-card="promptCard"
    :session-id="sessionId"
    :is-dark="isDark"
    :docked="docked"
  />

  <!-- 浏览器人工介入等待卡：提示用户在浏览器内操作并点击完成继续 -->
  <BrowserWaitUserCard
    v-else-if="kind === 'BROWSER_WAIT_USER'"
    :prompt-card="promptCard"
    :session-id="sessionId"
    :is-dark="isDark"
    :docked="docked"
  />
</template>
