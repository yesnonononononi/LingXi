<script setup lang="ts">
import {computed, inject, ref} from 'vue';
import type {PromptCardData} from '../../types/chat';
import {DECIDE_TOOL_CALL_KEY} from '../../types/toolDecision';
import {useCopyFeedback} from '../../composables/useCopyFeedback';
import {APPROVE_ACTION, normalizeOutcome, resolveApprovalState} from '../../utils/approvalOutcome';
import {canDecideCard} from '../../utils/toolCallCard';
import {
  CARD_ERROR_TEXT_CLASS,
  CARD_SURFACE_SHELL_CLASS,
  type CardTone,
  cardToneClass
} from '../../utils/cardUi';
import CardHeader from './CardHeader.vue';
import CardActionButton from './CardActionButton.vue';
import CollapseTransition from '../common/CollapseTransition.vue';
import {useI18n} from '../../i18n';

const props = defineProps<{
  /** 统一卡片数据（COMMAND 命令审批 / FILE_WRITE 文件改动审批） */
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

const isCollapsed = ref(false);
const isDismissed = ref(false);
const isSubmitting = ref(false);
const submittingAction = ref<'approve' | 'reject' | null>(null);
const errorMsg = ref('');
// 复制反馈（布尔键控；见 composables/useCopyFeedback.ts）
const { isCopied: copied, copy: copyRaw } = useCopyFeedback();

/**
 * 本组件同时承载两种审批形态：命令审批（正文是命令行）与文件改动审批（正文是目标路径）。
 *
 * <p>两者的批准/拒绝语义完全一致，只有类型标签、正文来源与已决文案不同 —— 不为此拆成两个组件，
 * 否则提交、按钮门控、折叠、错误提示这几段会各写一份，迟早漂移。</p>
 */
const isFileWrite = computed(() => props.promptCard.kind === 'FILE_WRITE');
/** 正文：命令审批取命令行，文件改动审批取目标路径；都缺时回落到卡片正文 */
const primaryText = computed(() => props.promptCard.command || props.promptCard.path || props.promptCard.content || '');
/** 模型声明的意图（content.intention）；缺失时整行不渲染 */
const targetIntention = computed(() => props.promptCard.intention || '');
/**
 * 停靠态的内容块自己承担卡面（纯白 / 纯黑 + 阴影、无边框）；非停靠态卡面由外层外壳承担，
 * 内容块不再叠第二层底色 —— 否则白底套白底，视觉中心反而糊成一片。
 */
const surfaceBlockClass = computed(() => props.docked ? 'rounded-2xl bg-lx-canvas shadow-lx-2 px-3.5 py-3' : '');
/** header 类型标签随形态变 */
const typeLabel = computed(() => isFileWrite.value ? t('chat.approval.fileTypeLabel') : t('chat.approval.typeLabel'));
/** 复制按钮文案随形态变 */
const copyActionLabel = computed(() => isFileWrite.value ? t('chat.approval.copyPath') : t('chat.approval.copyCommand'));
/** 已决态文案随形态变，避免「已批准执行该命令」出现在文件改动卡上 */
const approvedLabel = computed(() => isFileWrite.value ? t('chat.approval.fileApproved') : t('chat.approval.approved'));
const rejectedLabel = computed(() => isFileWrite.value ? t('chat.approval.fileRejected') : t('chat.approval.rejected'));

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

/** header 状态点语义色 */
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
    errorMsg.value = t('chat.approval.infoIncomplete');
    return;
  }
  isSubmitting.value = true;
  submittingAction.value = approved ? 'approve' : 'reject';
  errorMsg.value = '';

  try {
    await decideToolCall({
      conversationId: String(conversationId),
      toolCallId: String(toolCallId),
      action: approved ? 'APPROVE' : 'REJECT',
      expectedVersion: props.promptCard.version ?? null
    });
    // 卡片状态一律以回执携带的工具实体与后续 v3 事件为准，不在此自行改写。
  } catch (err: any) {
    errorMsg.value = err?.message || t('chat.approval.submitFailed');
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
    v-if="!isDismissed"
    :class="docked ? 'w-full overflow-hidden' : CARD_SURFACE_SHELL_CLASS"
  >
    <div :class="docked ? 'py-1 space-y-2' : 'p-4 space-y-2.5'">
      <!-- 1. 统一 header：状态点 + 类型标签；右侧折叠/关闭（关闭仅在已决态出现） -->
      <CardHeader :tone="headerTone" :type-label="typeLabel" :is-dark="isDark">
        <template #actions>
          <!-- ★ 待决策态不得移除操作入口：折叠 / 关闭均只在已决态出现 -->
          <button
            v-if="isResolved"
            type="button"
            @click="isCollapsed = !isCollapsed"
            class="p-1 text-lx-muted hover:text-lx-tertiary dark:hover:text-lx-secondary rounded transition cursor-pointer focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-lx-border/50"
                        :title="isCollapsed ? t('common.expand') : t('common.collapse')"
                        :aria-label="isCollapsed ? t('chat.approval.expandCard') : t('chat.approval.collapseCard')"
          >
            <svg :class="['w-3.5 h-3.5 transition-transform duration-200', isCollapsed ? '-rotate-90' : '']" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true">
              <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M19 9l-7 7-7-7" />
            </svg>
          </button>
          <!-- ★ 待决策态不得移除操作入口：只有已决态才允许关闭整卡 -->
          <button
            v-if="isResolved"
            type="button"
            @click="isDismissed = true"
            class="p-1 text-lx-muted hover:text-lx-tertiary dark:hover:text-lx-secondary rounded transition cursor-pointer focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-lx-border/50"
                        :title="t('common.close')"
            :aria-label="t('chat.approval.closeCard')"
          >
            <svg class="w-3.5 h-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true">
              <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M6 18L18 6M6 6l12 12" />
            </svg>
          </button>
        </template>
      </CardHeader>

      <!-- 2. 内容主体 (可折叠) -->
      <CollapseTransition>
        <div v-if="!isCollapsed">
          <div class="space-y-2.5">
            <!-- 命令展示区：只留「命令本体 + 意图」两件东西，命令加粗等宽当视觉中心，意图作旁边小字 -->
            <div
              v-if="primaryText"
              :class="[
                'group relative flex flex-wrap items-baseline gap-x-2.5 gap-y-1 pr-12',
                surfaceBlockClass
              ]"
            >
              <span class="min-w-0 break-all font-mono text-lx-fs-md font-semibold leading-relaxed text-lx-primary select-text">
                <span v-if="!isFileWrite" class="mr-1.5 font-normal text-lx-muted select-none">$</span>{{ primaryText }}
              </span>
              <span v-if="targetIntention" class="min-w-0 break-all text-xs leading-relaxed text-lx-muted">
                <span class="font-medium">{{ t('chat.approval.intention') }}</span>{{ targetIntention }}
              </span>

              <!-- 复制：默认隐形，悬停/聚焦才出现，不与命令本体抢视觉权重 -->
              <button
                type="button"
                @click="copyText"
                :aria-label="copyActionLabel"
                :title="copyActionLabel"
                :class="[
                  'absolute right-1 top-1 cursor-pointer rounded-md p-1 opacity-0 transition group-hover:opacity-100 focus-visible:opacity-100 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-lx-border/50',
                  copied ? 'text-lx-success opacity-100' : 'text-lx-faint hover:text-lx-primary'
                ]"
              >
                <svg v-if="copied" class="h-3.5 w-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true">
                  <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M5 13l4 4L19 7" />
                </svg>
                <svg v-else class="h-3.5 w-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true">
                  <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M8 5H6a2 2 0 00-2 2v12a2 2 0 002 2h10a2 2 0 002-2v-1M8 5a2 2 0 002 2h2a2 2 0 002-2M8 5a2 2 0 012-2h2a2 2 0 012 2m0 0h2a2 2 0 012 2v3m2-4H10m0 0l3-3m-3 3l3 3" />
                </svg>
              </button>
            </div>

            <!-- 已决断状态提示（二级信息，统一对比度） -->
            <div
              v-if="isResolved"
              :class="['flex items-center gap-2 py-2 px-3 rounded-xl text-xs font-medium select-none', cardToneClass(headerTone, isDark)]"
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

            <!-- 错误提示 -->
            <div v-if="errorMsg" :class="['text-xs font-medium', CARD_ERROR_TEXT_CLASS]">
              {{ errorMsg }}
            </div>

            <!-- 3. 底部操作栏 (未决断时展示；卡面已无描边，这里只用留白分隔) -->
            <div v-if="!isResolved" class="flex select-none items-center justify-end gap-2.5 pt-1">
              <CardActionButton
                tone="danger"
                variant="outline"
                :loading="submittingAction === 'reject'"
                :disabled="isSubmitting"
                :is-dark="isDark"
                @click="handleReject"
              >
                <template #icon>
                  <svg class="w-3.5 h-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true">
                    <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M6 18L18 6M6 6l12 12" />
                  </svg>
                </template>
                                {{ t('chat.approval.rejectAction') }}
              </CardActionButton>

              <CardActionButton
                tone="neutral"
                emphasis="accent"
                :loading="submittingAction === 'approve'"
                :disabled="isSubmitting"
                :is-dark="isDark"
                @click="handleApprove"
              >
                <template #icon>
                  <svg class="w-3.5 h-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true">
                    <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2.2" d="M5 13l4 4L19 7" />
                  </svg>
                </template>
                                {{ t('chat.approval.approveAction') }}
              </CardActionButton>
            </div>
          </div>
        </div>
      </CollapseTransition>
    </div>
  </div>
</template>
