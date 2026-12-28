
<template>
  <div v-bind="messageTargetAttrs" data-slot="message-item" :class="['w-full py-3 px-2 sm:px-4 transition-colors', props.message.role === 'user' && !isDelegatedTask ? 'flex justify-end' : 'flex justify-start']">
    <DelegatedTaskMessage
      v-if="isDelegatedTask"
      :content="props.message.content"
      :recipientName="props.taskRecipientName"
    />
    
    <!-- 1. 用户消息展示样式 (匹配左图：无头像，柔和浅蓝背景圆角气泡，下方展示时间与复制图标) -->
    <div v-else-if="props.message.role === 'user'" class="flex min-w-0 max-w-full flex-col items-end sm:max-w-2xl group" data-testid="user-message">
      <SlotOutlet name="conversation.message.userBody" kind="single" :owner="userBodySlotProps">
      <component :is="injectedUserBody" v-if="injectedUserBody" v-bind="userBodySlotProps" />
      <template v-else>
      <!-- 气泡内容 -->
      <div class="relative flex min-w-0 max-w-full items-center gap-2">
        <!-- 报错标识已移除：失败是轮次的属性，由回答组统一渲染（turn.status=FAILED + errorReason） -->
        <!-- 气泡底色与正文色只认主题令牌（--lx-user-bubble-bg / -ink）：明暗两套值在 tokens.css
             里成对给，组件里不再有 isDark 三元；明暗两套均以细描边 + 轻阴影与画布分层。 -->
        <SlotOutlet
          name="conversation.message.bubble"
          kind="hoc"
          :owner="userBubbleSlotProps"
        >
        <div
          data-testid="user-message-bubble"
          data-slot="user-message-bubble"
          :class="[
            'min-w-0 max-w-full rounded-[22px] border border-lx-border-subtle shadow-lx-1 text-lx-fs-xl leading-relaxed transition-colors [overflow-wrap:anywhere] overflow-hidden bg-lx-user-bubble-bg text-lx-user-bubble-ink',
            userBubbleCompact || hasUserMedia ? 'p-2' : 'px-[18px] py-2.5',
          ]"
        >
          <!-- 图片区：普通上传图与带标注的图片评论排在同一行方形格里 -->
          <UserMediaGrid
            v-if="hasUserMedia"
            :class="userMediaFollowed ? 'mb-2' : ''"
            :items="userMediaItems"
            @preview="openNamedImagePreview"
          />
          <!-- 结构化代码行评论集（来自 inputSchemas: code_review） -->
          <div
            v-if="structuredCodeReviews.length"
            class="flex flex-wrap gap-1.5 whitespace-normal"
            :class="(userAttachments.length || userMessageParts.length) ? 'mb-2' : ''"
            data-testid="user-message-schema-line-reviews"
          >
            <UserLineReviewSet
              v-for="(items, idx) in structuredCodeReviews"
              :key="idx"
              :items="items"
            />
          </div>
          <!-- 结构化技能选择（来自 inputSchemas: skill）：只显技能名，正文是模型输入、不进气泡 -->
          <div
            v-if="structuredSkills.length"
            class="flex flex-wrap gap-x-2 gap-y-1 whitespace-normal font-semibold"
            :class="(userAttachments.length || userMessageParts.length || hasUserMedia || structuredCodeReviews.length) ? 'mb-2' : ''"
            data-testid="user-message-skills"
          >
            <span v-for="skill in structuredSkills" :key="skill.name" data-testid="user-message-skill">{{ skill.name }}</span>
          </div>
          <!-- 发送意图标签：只有「计划模式发出」与「挂在目标下」才标，AUTO 不标 —— 每条都标等于没标。
               标签进气泡内、与正文同一行（`/plan 1111`）：放在气泡外看着像两条消息，
               而它本来就属于这条提问。有正文时并到第一个文本片段前面，没有正文时单独一行。 -->
          <div v-if="originTagViews.length && !userHasTextPart" class="mb-2 flex flex-wrap items-center gap-1">
            <MessageOriginTag
              v-for="tag in originTagViews"
              :key="tag.testId"
              :test-id="tag.testId"
              :label="tag.label"
              :title="tag.tip"
            />
          </div>
          <!-- 会话文件附件：纯文件卡片，点击调用系统默认程序打开 -->
          <div
            v-if="userAttachments.length"
            class="flex flex-wrap gap-1.5 whitespace-normal"
            :class="userMessageParts.length ? 'mb-2' : ''"
            data-testid="user-message-attachments"
          >
            <MessageAttachmentCard
              v-for="attachment in userAttachments"
              :key="attachment.id"
              :attachment="attachment"
              :is-dark="isDark"
              :opening="openingAttachmentId === attachment.id"
              :error="attachmentOpenError?.id === attachment.id ? attachmentOpenError.message : undefined"
              :menu-enabled="attachmentMenuEnabled"
              @open="handleOpenAttachment"
              @preview="handlePreviewAttachment"
              @reveal-local-file="handleRevealAttachment"
            />
          </div>
          <!-- 正文按类型分派：纯文本 / 代码行评论占位标签 / 长文本与文档卡片 -->
          <div v-if="userMessageParts.length" class="flex min-w-0 flex-col gap-2">
            <template v-for="(part, index) in userMessageParts" :key="part.id">
              <div
                v-if="part.kind === 'text'"
                class="whitespace-pre-wrap"
                :class="hasUserMedia ? 'px-2 pb-1' : ''"
                data-testid="user-message-text"
              >
                <MessageOriginTag
                  v-for="tag in (index === firstTextPartIndex ? originTagViews : [])"
                  :key="tag.testId"
                  class="mr-1"
                  :test-id="tag.testId"
                  :label="tag.label"
                  :title="tag.tip"
                />{{ part.text }}
              </div>
              <!-- 一次送审的多个评论块合成一个评论集，不为每条评论各发一个标签 -->
              <div
                v-else-if="part.kind === 'lineReview'"
                class="flex flex-wrap gap-1.5 whitespace-normal"
                data-testid="user-message-line-review"
              >
                <UserLineReviewSet :items="part.items" />
              </div>
              <div
                v-else
                class="flex flex-wrap gap-1.5 whitespace-normal"
                data-testid="user-message-documents"
              >
                <PastedDocumentCard
                  :document="part.document"
                  :is-dark="isDark"
                  readonly
                  @preview="openUserDocumentPreview(part.document)"
                />
              </div>
            </template>
          </div>
        </div>
        </SlotOutlet>
      </div>

      <!-- 气泡下方时间与复制图标 (完全匹配左图)；受理被拒的气泡额外标「未发送」并给重发入口 -->
      <div class="flex items-center gap-2 mt-1.5 text-lx-fs-md text-lx-faint pr-1 select-none">
        <span>{{ displayTime }}</span>
        <span v-if="props.message.isResumeSupplement">{{ t('chat.controls.supplementLabel') }}</span>
        <!-- 受理被拒：这条消息后端不存在（未进 transcript / 未进模型上下文），绝不呈现成已发送 -->
        <template v-if="props.message.unsent">
          <span class="text-lx-warning dark:text-lx-warning font-medium" data-testid="unsent-badge">
            {{ t('chat.message.unsent') }}
          </span>
          <button
            type="button"
            @click="emit('resendUnsent', props.message.id)"
            class="text-lx-accent hover:text-lx-accent-hover dark:text-lx-accent dark:hover:text-lx-accent-hover transition p-0.5"
            :title="t('chat.message.resendTip')"
          >
            {{ t('chat.message.resend') }}
          </button>
        </template>
        <button
          data-testid="user-message-copy"
          @click="copyContent"
          class="hover:text-lx-tertiary dark:hover:text-lx-secondary transition p-0.5"
          :title="copied ? t('common.copied') : t('chat.message.copyContent')"
        >
          <CopyStateIcon :copied="copied" iconClass="w-3.5 h-3.5" />
        </button>
        <button v-if="!props.message.unsent && !props.message.isResumeSupplement && props.message.turnId"
          type="button" data-testid="edit-resend" :disabled="!props.canResend || !props.message.serverMessageId"
          :aria-label="t('chat.controls.editResend')" :title="resendTitle" @click="emit('editResend', props.message)"
          class="hover:text-lx-tertiary dark:hover:text-lx-secondary transition p-0.5 cursor-pointer disabled:opacity-40 disabled:cursor-not-allowed">
          <svg class="w-3.5 h-3.5" aria-hidden="true" fill="none" stroke="currentColor" viewBox="0 0 24 24">
            <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="m16 4 4 4M4 20l4.5-1 12-12a2.8 2.8 0 0 0-4-4l-12 12L4 20Z" />
          </svg>
        </button>
      </div>
      </template>
      </SlotOutlet>

      <!-- 放大查看复用全站唯一的 ImageLightbox -->
      <ImageLightbox
        :open="previewImage !== null"
        :src="previewImage?.url ?? ''"
        :name="previewImage?.name ?? ''"
        test-id="user-image-lightbox"
        @close="closeImagePreview"
      />
      <PastedDocumentPreviewModal
        :open="isUserDocumentPreviewOpen"
        :document="previewingUserDocument"
        :is-dark="isDark"
        readonly
        @close="closeUserDocumentPreview"
      />
    </div>

    <!-- 2. Agent 回复展示样式 (匹配右图：无头像，顶部折叠"已思考 >"及分割线，正文高亮，底部丰富状态操作栏) -->
    <div v-else class="flex flex-col items-start w-full max-w-lx-chat space-y-2.5">
      
      <SlotOutlet
        v-if="processParts.length || props.message.isExploring"
        name="conversation.process.panel"
        kind="single"
        :owner="{ messageId: props.message.id, isExploring: !!props.message.isExploring }"
      >
      <div class="w-full min-w-0" data-testid="whole-process" data-slot="process-panel">
        <button v-if="showWholeProcessToggle" type="button" data-testid="whole-process-toggle" :aria-expanded="wholeProcessExpanded"
          class="inline-flex max-w-full min-w-0 items-center gap-1.5 py-0.5 text-left text-lx-fs-md font-normal text-lx-muted hover:text-lx-secondary transition-colors cursor-pointer"
          @click="processExpansion = !wholeProcessExpanded">
          <span class="tabular-nums">{{ wholeProcessLabel }}</span>
          <svg class="h-3.5 w-3.5 shrink-0 opacity-80 transition-transform" :class="wholeProcessExpanded ? 'rotate-90' : ''"
            viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true">
            <path stroke-linecap="round" stroke-linejoin="round" d="m9 5 7 7-7 7" />
          </svg>
          <span v-if="!wholeProcessExpanded && wholeProcessStatus" class="min-w-0 truncate text-lx-fs-sm text-lx-warning dark:text-lx-warning"
            data-testid="whole-process-status">{{ wholeProcessStatus }}</span>
        </button>
        <!-- 执行结束自动收束（processExpansion === null）直接切到收起态，避免上方过程区缩高带动刚升格的正文从下方冲入；用户手动点击仍保留平滑动画 -->
        <CollapseTransition :disabled="!wholeProcessAnimated" @after-leave="onWholeProcessAfterLeave">
          <div v-show="wholeProcessExpanded" class="pt-1 space-y-2.5" data-testid="whole-process-content">
            <template v-for="(part, partIndex) in processViews.parts"
              :key="part.kind === 'text' ? part.part.id : part.segment.id">
              <div v-if="part.kind === 'text'" class="w-full select-text" data-testid="process-text">
                <MarkdownRenderer v-if="wholeProcessRendered" :content="part.part.message.text" :is-dark="isDark" :process-text="true"
                  :smooth-streaming="true"
                  :reveal-initial="props.message.turnState?.texts[part.part.id]?.complete === false"
                  :streaming="!!props.message.isThinking && !props.message.isSuspended && !props.message.isComplete" />
              </div>
              <SlotOutlet
                v-else
                name="conversation.process.segment"
                kind="single"
                :owner="{ visible: wholeProcessRendered, isDark, sessionId: props.sessionId }"
              >
                <ChatProcessSegment :visible="wholeProcessRendered" :view="part" :sweep="part.sweep"
                  :await-model="partIndex === awaitModelSegmentIndex" :message="props.message" :turn="props.turn"
                  :session-id="props.sessionId" :is-dark="isDark" />
              </SlotOutlet>
            </template>
            <!-- 过程区为空 = 请求已发出但模型一个字都没吐，此时唯一成立的状态是「在等」。
                 扫光挂在内层文字上（与正文占位、段标题占位同一份 `.lx-sweep-text`）：
                 它靠 background-clip 裁切自身文字，挂到外层容器会把容器的边框/背景一起裁掉。 -->
            <div v-if="!processParts.length && awaitModelResponse" class="text-lx-fs-md text-lx-muted" role="status">
              <span class="lx-sweep-text">{{ t('chat.message.awaitModelResponse') }}</span>
            </div>
          </div>
        </CollapseTransition>
      </div>
      </SlotOutlet>

      <!-- 终态说明行：整条回答唯一展示失败原因/取消说明的位置（无过程区时同样展示，只在组尾出一次）。 -->
      <div v-if="executionNotice && isGroupTail !== false" data-testid="whole-process-notice"
        class="w-full whitespace-pre-wrap break-words text-lx-fs-md"
        :class="executionNotice.failed ? 'text-lx-danger' : 'text-lx-muted'">{{ executionNotice.text }}</div>

      <InteractionCards :entries="cardItems" :tool-calls="props.message.toolCalls"
        :session-id="props.sessionId" :is-dark="isDark" />

      <!-- 上下文压缩提示：与「模型重试」是两件不同的事，各自有唯一实现 -->
      <transition name="context-compact-fade">
        <div
          v-if="isCompressingContextActive"
          role="status"
          class="w-full my-3 py-1 flex items-center gap-3 select-none context-compact-bar"
          :title="compactingTitle"
        >
          <!-- 两侧等分剩余空间，保证提示始终居中。 -->
          <div class="flex-1 min-w-0 h-[1px] bg-lx-surface-active dark:bg-lx-surface-active/60"></div>

          <div class="flex items-center gap-1.5 text-lx-fs-md text-lx-muted font-normal shrink-0">
            <svg class="w-3.5 h-3.5 opacity-80 shrink-0" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z"></path>
              <polyline points="14 2 14 8 20 8"></polyline>
              <line x1="16" y1="13" x2="8" y2="13"></line>
              <line x1="16" y1="17" x2="8" y2="17"></line>
              <polyline points="10 9 9 9 8 9"></polyline>
            </svg>
            <span class="context-compact-shimmer-text">{{ t('chat.message.compressing') }}</span>
          </div>

          <div class="flex-1 min-w-0 h-[1px] bg-lx-surface-active dark:bg-lx-surface-active/60"></div>

        </div>
      </transition>

      <!-- 模型调用失败、等待重试：实现在 ModelRetryNotice，子会话详情复用同一个组件 -->
      <ModelRetryNotice v-if="props.message.modelRetry" :retry="props.message.modelRetry" />

      <!-- 回复正文 (使用 Markdown 渲染，包含代码高亮、代码块复制、表格与列表) -->
      <div
        v-if="bodyVisible"
        data-slot="assistant-body"
        class="w-full text-lx-fs-xl font-normal my-1"
      >
        <slot name="body" v-bind="bodySlotProps">
          <SlotOutlet name="conversation.message.body" kind="single" :owner="bodySlotProps">
            <!-- 兜底实现与宿主注册项指向同一份组件（MessageBodyDefault），不存在两份渲染代码漂移。 -->
            <component :is="injectedBody" v-if="injectedBody" v-bind="bodySlotProps" />
            <MessageBodyDefault v-else v-bind="bodySlotProps" />
          </SlotOutlet>
        </slot>
      </div>

      <!-- 轮次提示（保留输入、外部代理会话重建等）：与失败原因同列，按标记分段渲染 -->
      <template v-if="isGroupTail !== false">
        <div v-for="notice in turnNotices" :key="notice" role="status"
             class="whitespace-pre-wrap text-lx-fs-md text-lx-muted">{{ notice }}</div>
      </template>

      <!-- 本轮改动文件清单：数据随轮次视图同帧到达，卡片本身不发请求 -->
      <SlotOutlet
        v-if="isMessageCompleted && isGroupTail !== false"
        name="conversation.turn.fileChangeCard"
        kind="single"
        :owner="{ sessionId, isDark, count: props.message.turnFileChanges?.length ?? 0 }"
      >
        <TurnFileChangeCard
          :items="props.message.turnFileChanges"
          :sessionId="sessionId"
          :isDark="isDark"
        />
      </SlotOutlet>

      <!-- 出现时机契约：活跃期只跟随后端终结/开始事件（isMessageCompleted）；非活跃期按 turnId 回答组 -->
      <!-- 收敛为组尾一次（isGroupTail !== false），避免同一轮次「本地气泡 + 对账行」并存时双工具条 -->
      <div v-if="isMessageCompleted && isGroupTail !== false" data-slot="message-actions-bar" class="flex flex-wrap items-center gap-4 pt-1 text-lx-fs-md text-lx-muted select-none">
        <slot name="actions" v-bind="actionsSlotProps">
          <SlotOutlet name="conversation.message.actions" kind="single" :owner="actionsSlotProps">
            <component :is="injectedActions" v-if="injectedActions" v-bind="actionsSlotProps" />
            <MessageActionsBar v-else v-bind="actionsSlotProps" />
          </SlotOutlet>
        </slot>
      </div>
    </div>


  </div>
</template>
<script setup lang="ts">
import {computed, inject, ref, watch} from 'vue';
import SlotOutlet from '../../extensions/slots/SlotOutlet.vue';
import type {
  ChatMessageActionsSlotProps,
  ChatMessageBodySlotProps,
  ChatMessageUserBodySlotProps,
  ChatMessageUserBubbleSlotProps,
} from '../../types/chatMessageSlots';
import {CHAT_MESSAGE_SLOTS_KEY} from '../../types/chatMessageSlots';
import type {ChatMessage, ChatTurn, MessageAttachment, ProcessTimelineItem, SubSessionVO} from '../../types/chat';
import {toPromptCardData} from '../../utils/toolCallCard';
import {buildProcessTimeline} from '../../utils/processTimeline';
import {buildProcessSegments} from '../../utils/processSegments';
import {deriveProcessSummaries, deriveProcessViews} from '../../utils/processViewModel';
import {formatProcessStatus} from '../../utils/processHeadline';
import {
  isActiveTurnStatus,
  isBranchableTurn,
  isFailedTurnStatus,
  isTerminalTurnStatus,
  toTurnStatus,
  turnStatusLabel
} from '../../utils/turnStatus';
import {formatCompactDuration, formatDurationOrPlaceholder} from '../../utils/format';
import {resolveTokenUsage} from '../../utils/tokenUsage';
import {resolveAwaitModelResponse} from '../../utils/awaitModelResponse';
import {resolveExecutionNotice} from '../../utils/executionNotice';
import {hasPendingTool, hasTerminalEvidence, resolveTurnRunning} from '../../utils/turnRunning';
import MessageActionsBar from './MessageActionsBar.vue';
import MessageOriginTag from './MessageOriginTag.vue';
import TurnFileChangeCard from './TurnFileChangeCard.vue';
import {useCopyFeedback} from '../../composables/useCopyFeedback';
import {useTheme} from '../../composables/useTheme';
import {t} from '../../i18n';
import MarkdownRenderer from './MarkdownRenderer.vue';
import MessageBodyDefault from './MessageBodyDefault.vue';
import ModelRetryNotice from './ModelRetryNotice.vue';
import DelegatedTaskMessage from './DelegatedTaskMessage.vue';
import InteractionCards from './InteractionCards.vue';
import {isDockedPendingCardEntry, type PromptCardEntry} from '../../utils/promptCardGroups';
import CollapseTransition from '../common/CollapseTransition.vue';
import CopyStateIcon from '../common/CopyStateIcon.vue';
import ImageLightbox from '../common/ImageLightbox.vue';
import ChatProcessSegment from './ChatProcessSegment.vue';
import MessageAttachmentCard from './MessageAttachmentCard.vue';
import PastedDocumentCard from './PastedDocumentCard.vue';
import PastedDocumentPreviewModal from './PastedDocumentPreviewModal.vue';
import UserLineReviewSet from './UserLineReviewSet.vue';
import UserMediaGrid from './UserMediaGrid.vue';
import {toUserMediaItems, type UserMediaItem} from '../../utils/userMedia';
import {
  toUserLineReviewItems,
  type CodeReviewSchema,
  type ImageReviewSchema,
  type SkillSchema,
} from '../../types/chatInputSchema';
import type {PastedDocument} from '../../utils/pastedDocument';
import {parseUserMessageParts} from '../../utils/userMessageParts';
import {openSessionAttachment, resolveSessionAttachmentFile} from '../../utils/openSessionAttachment';
import {isDesktop, revealFileInFolder} from '../../utils/platform';
import {FILE_PREVIEW_KEY} from '../../types/filePreview';
import {splitMessageAttachments} from '../../utils/messageAttachment';
import {sessionAttachmentUrl} from '../../services/draft';
import {mediaUrl} from '../../utils/apiToken';
import {MESSAGE_ID_ATTR, MESSAGE_ROLE_ATTR} from '../../utils/contextMenu';

const props = defineProps<{
  message: ChatMessage;
  taskRecipientName?: string;
  subSessions?: SubSessionVO[];
  isDark?: boolean;
  /** 消息所属会话 id：互动卡片的决策接口据此定位 */
  sessionId?: string | number;
  /**
   * 本条消息所属回答组的轮次信息（按 turnId 从会话轮次表解析）。
   * null = 无轮次（旧数据 / 未采集），**绝不**回落成会话累计用量或 0。
   */
  turn?: ChatTurn | null;
  /**
   * 是否为所在回答组的末条：仅组尾展示一次执行元信息（模型/提供方/token/状态/总历时），
   * 避免「同一执行跨页」时两个部分组各挂一次。
   */
  isGroupTail?: boolean;
  isLastAssistant?: boolean;
  isSending?: boolean;
  canResend?: boolean;
  /** 禁用编辑重发时的自定义提示（外部 ACP 会话不支持编辑重发时由宿主传入）。 */
  resendDisabledReason?: string;
  /** 禁用分叉时的自定义提示（外部 ACP 会话中段轮次或不支持 session/fork 时传入）。 */
  branchDisabledReason?: string;
  /** 主会话启用底部未决卡片停靠时，消息流只保留 PLAN 与已决卡片 */
  dockPendingInteractionCards?: boolean;
}>();

/**
 * 消息落点属性：让右键菜单认出「选中的是哪条消息的正文」。
 *
 * <p>属性名来自 `utils/contextMenu` 的常量，探测方读同一份 —— 组件里不写死字面量。
 * 角色恒在（未同步的消息也有角色），消息 id 可能还没有，此时菜单仍能定位到这条消息。</p>
 */
const messageTargetAttrs = computed(() => ({
  [MESSAGE_ROLE_ATTR]: props.message.role,
  [MESSAGE_ID_ATTR]: props.message.serverMessageId ?? undefined,
}));

const { isDark: globalIsDark } = useTheme();
/**
 * 气泡内要展示的轮次标记。
 *
 * <p>只认后端快照（{@code goalId}）：绝不用输入区当前状态反推历史 ——
 * 那会把「现在选了目标」印到三小时前的普通提问上。</p>
 */
const originTagViews = computed(() => {
  if (props.message.role !== 'user') return [];
  const views: { testId: string; label: string; tip: string }[] = [];
  if (props.message.goalId) {
    views.push({ testId: 'user-message-goal-tag', label: '🎯', tip: t('chat.message.goalSubmittedTip') });
  }
  return views;
});
const userAttachmentsPartition = computed(() => splitMessageAttachments(props.message.attachments));
const userAttachments = computed(() => userAttachmentsPartition.value.files);
const userImageUrls = computed(() => {
  const fromUnified = props.sessionId
    ? userAttachmentsPartition.value.images.map(item => sessionAttachmentUrl(props.sessionId!, item.id))
    : [];
  const fromLegacy = (props.message.imageUrls ?? (props.message.imageUrl ? [props.message.imageUrl] : []))
    // 历史里的地址可能带着配对当时的凭证落库，换密钥后那串已经失效；媒体地址统一由 mediaUrl 重新配凭证。
    .map(mediaUrl);
  return Array.from(new Set([...fromUnified, ...fromLegacy]));
});
const openingAttachmentId = ref<string | null>(null);
const attachmentOpenError = ref<{ id: string; message: string } | null>(null);
/** 右键菜单只在桌面端可用：临时副本、文件管理器与预览框都是主进程能力。 */
const attachmentMenuEnabled = isDesktop();
/** 右侧预览的注入通道；由 ChatView 提供，独立挂载时没有。 */
const openFilePreview = inject(FILE_PREVIEW_KEY, null);

const handleOpenAttachment = async (attachment: MessageAttachment): Promise<void> => {
  if (openingAttachmentId.value) return;
  openingAttachmentId.value = attachment.id;
  attachmentOpenError.value = null;
  try {
    const result = await openSessionAttachment({
      sessionId: props.sessionId,
      attachmentId: attachment.id,
      name: attachment.name,
      extension: attachment.extension,
    });
    if (!result.ok && result.error) {
      attachmentOpenError.value = { id: attachment.id, message: result.error };
    }
  } finally {
    if (openingAttachmentId.value === attachment.id) {
      openingAttachmentId.value = null;
    }
  }
};

/**
 * 把会话附件落到本机临时目录，返回可交给文件管理器与预览框的绝对路径。
 *
 * <p>附件元数据里没有绝对路径（原件在后端数据目录，前端从不持有），主进程写下的临时副本是渲染层
 * 唯一的本机文件。落盘失败沿用卡片下方那条错误提示，与点开失败同一个出口。</p>
 */
const materializeAttachment = async (attachment: MessageAttachment): Promise<string | null> => {
  if (openingAttachmentId.value) return null;
  openingAttachmentId.value = attachment.id;
  attachmentOpenError.value = null;
  try {
    const result = await resolveSessionAttachmentFile({
      sessionId: props.sessionId,
      attachmentId: attachment.id,
      name: attachment.name,
      extension: attachment.extension,
    });
    if (!result.ok) {
      attachmentOpenError.value = { id: attachment.id, message: result.error };
      return null;
    }
    return result.path;
  } finally {
    if (openingAttachmentId.value === attachment.id) {
      openingAttachmentId.value = null;
    }
  }
};

/** 右键「预览」：唤起右侧预览框读那份本机副本。 */
const handlePreviewAttachment = async (attachment: MessageAttachment): Promise<void> => {
  const path = await materializeAttachment(attachment);
  if (path) {
    openFilePreview?.({path});
  }
};

/** 右键「在文件管理器中打开」：定位那份本机副本（文件名仍是用户上传时的名字）。 */
const handleRevealAttachment = async (attachment: MessageAttachment): Promise<void> => {
  const path = await materializeAttachment(attachment);
  if (path) {
    void revealFileInFolder(path);
  }
};
/**
 * 用户消息正文的片段集合：按来源格式分派渲染器（见 `utils/userMessageParts.ts`）。
 *
 * <p>委派任务消息走另一路（`DelegatedTaskMessage`），不进这里。</p>
 */
const structuredImageReviews = computed<ImageReviewSchema[]>(() =>
  props.message.role === 'user' && !isDelegatedTask.value
    ? (props.message.inputSchemas ?? []).filter((s): s is ImageReviewSchema => s.type === 'image_review')
    : []
);
/** 气泡里的图片格：普通图片与图片评论集摊平成同一种数据，尺寸只在 {@link UserMediaGrid} 一处。 */
const userMediaItems = computed<UserMediaItem[]>(() => toUserMediaItems({
  images: userImageUrls.value.map((src, index) => ({
    src,
    name: t('chat.message.userUploadIndex', {index: index + 1}),
  })),
  reviews: structuredImageReviews.value,
  sessionId: props.sessionId,
}));
const hasUserMedia = computed(() => userMediaItems.value.length > 0);
const structuredCodeReviews = computed(() =>
  props.message.role === 'user' && !isDelegatedTask.value
    ? (props.message.inputSchemas ?? [])
        .filter((s): s is CodeReviewSchema => s.type === 'code_review')
        .map((schema, idx) => toUserLineReviewItems(schema, `schema_lr_${idx}`))
        .filter(items => items.length > 0)
    : []
);
const structuredSkills = computed<SkillSchema[]>(() =>
  props.message.role === 'user' && !isDelegatedTask.value
    ? (props.message.inputSchemas ?? []).filter((s): s is SkillSchema => s.type === 'skill')
    : []
);
const userMessageParts = computed(() =>
  props.message.role === 'user' && !isDelegatedTask.value
    ? parseUserMessageParts(props.message.content)
    : []
);
const userHasTextPart = computed(() => userMessageParts.value.some(part => part.kind === 'text'));
/** 插槽契约里的纯文本投影：多段文本按空行拼回，插件消费者不需要知道内部是分片渲染的。 */
const userMessageText = computed(() =>
  userMessageParts.value
    .flatMap(part => (part.kind === 'text' ? [part.text] : []))
    .join('\n\n')
);
/** 插槽契约里的文档投影：显式标记与长文本收敛出来的卡片同属「文档」。 */
const userMessageDocuments = computed(() =>
  userMessageParts.value.flatMap(part => (part.kind === 'document' || part.kind === 'longText' ? [part.document] : []))
);
/** 意图标签跟随第一个文本片段；没有文本时在顶部单独一行。 */
const firstTextPartIndex = computed(() => userMessageParts.value.findIndex(part => part.kind === 'text'));
/** 没有正文文本时整块都是卡片/标签，内边距收窄一圈。 */
const userBubbleCompact = computed(() => !userHasTextPart.value);
/** 图片格下方是否还有别的内容：有才留间距，纯图片气泡四边等距。 */
const userMediaFollowed = computed(() => !!(userAttachments.value.length
  || userMessageParts.value.length
  || structuredCodeReviews.value.length
  || structuredSkills.value.length
  || (!userHasTextPart.value && originTagViews.value.length)));
const previewingUserDocument = ref<PastedDocument | null>(null);
const isUserDocumentPreviewOpen = ref(false);
const openUserDocumentPreview = (doc: PastedDocument) => {
  previewingUserDocument.value = doc;
  isUserDocumentPreviewOpen.value = true;
};
const closeUserDocumentPreview = () => {
  isUserDocumentPreviewOpen.value = false;
  previewingUserDocument.value = null;
};
const resendTitle = computed(() => !props.message.serverMessageId ? t('chat.controls.messageSyncPending')
  : !props.canResend ? (props.resendDisabledReason || t('chat.controls.waitUntilIdle')) : t('chat.controls.editResend'));
const isDark = computed(() => props.isDark ?? globalIsDark.value);
/**
 * 上下文压缩条显示判定：已终态的轮次一律不显示。
 */
const isCompressingContextActive = computed(() => {
  if (props.message.isComplete) return false;
  if (props.message.turnStatus === 'COMPLETED' || props.message.turnStatus === 'FAILED' || props.message.turnStatus === 'CANCELLED') {
    return false;
  }
  return Boolean(props.message.isCompressingContext);
});

/**
 * 上下文压缩提示的 title：权威用量缺失时退回提示文案本身。
 *
 * <p>重试提示**不在这里**：它有自己的组件与文案实现（{@code ModelRetryNotice} +
 * {@code views/chat/modelRetryStatus.ts}），两件事共用一个字段时，谁覆盖谁全靠
 * 三元表达式里的先后顺序，改一个必然踩另一个。</p>
 */
const compactingTitle = computed(() => props.message.contextUsage?.tokenCount
  ? t('chat.message.contextTitle', {
    used: props.message.contextUsage.tokenCount,
    max: props.message.contextUsage.maxTokens || 0
  })
  : t('chat.message.compressing'));
// 快照先于摘要到达时也必须使用后端父轮次，避免任务正文短暂套上用户气泡样式。
const isDelegatedTask = computed(() => props.message.role === 'user'
  && !!(props.message.parentTurnId ?? props.turn?.parentTurnId));

/**
 * 宿主注册的插槽渲染器（三级解析的中间层：父级 `$slots` > 宿主注入 > 内置默认）。
 *
 * <p>必须**按字段判空**，不能按对象真值判：宿主 `provide(CHAT_MESSAGE_SLOTS_KEY, {})` 时对象为真
 * 但两个字段缺省，按对象真值判会把两侧都当成「已注册」，结果渲染出空白。
 * `inject` 的默认值给 `undefined`，与「未注册」语义一致。</p>
 */
const slotOverrides = inject(CHAT_MESSAGE_SLOTS_KEY, undefined);
const injectedBody = computed(() => slotOverrides?.body);
const injectedActions = computed(() => slotOverrides?.actions);
const injectedUserBody = computed(() => slotOverrides?.userBody);

defineSlots<{
  /** 正文内容。外层容器/class/时机由组件拥有，本插槽只替换容器内部。 */
  body(props: ChatMessageBodySlotProps): unknown;
  /** 底部工具条内容。同上，容器与出现时机由组件拥有。 */
  actions(props: ChatMessageActionsSlotProps): unknown;
}>();



const emit = defineEmits<{
  (e: 'selectSubSession', id: string | number): void;
  /** 重发一条「未发送」的提问（受理被拒留下的本地气泡）。 */
  (e: 'resendUnsent', messageId: string): void;
  (e: 'editResend', message: ChatMessage): void;
  /** 以该组轮次为界分叉会话：只带轮次 id，会话 id 由宿主按当前会话补齐。 */
  (e: 'branch', turnId: string): void;
}>();

// 复制反馈（消息正文按布尔键控；见 composables/useCopyFeedback.ts）
const { isCopied: copied, copy: copyContentRaw } = useCopyFeedback();

const processTimeline = computed(() => buildProcessTimeline(props.message));
const processParts = computed(() => buildProcessSegments(processTimeline.value, props.subSessions, props.sessionId));
// 层一：只依赖分段结果（token 级失效）—— 每个 token 只重算摘要，不重算视图。
const processSummaries = computed(() => deriveProcessSummaries(processParts.value, props.subSessions));
// 层二：只重新算 mode/headline（轮次级失效，O(#段)）。只翻 ongoing 时上面两层全部命中缓存。
const processViews = computed(() => deriveProcessViews(
  processParts.value, processSummaries.value, processIsOngoing.value));

/** 终态底栏不依赖正文，只有思考内容也必须展示；须在完成判据首次求值前声明。 */
const isTerminalTurn = computed(() => props.message.cancelled === true || props.message.failed === true);

/**
 * 本条消息所属轮次的权威状态（大写归一）。
 *
 * <p><b>唯一来源</b>：消息自带的 `turnStatus`（后端逐条下发）优先，其次才是组绑定来的轮次摘要。
 * 「是否在跑 / 过程是否 ongoing / 是否终态执行 / 能否展示底栏」四处判据全部读它 ——
 * 别再各自 `String(props.turn?.status ?? '')` 一遍，改一处漏三处的事故已经有过。</p>
 */
const turnStatus = computed(() => String(props.message.turnStatus ?? props.turn?.status ?? '').toUpperCase());

/**
 * 能否从这里分叉：这一轮的轮次已终结，且轮次快照到位（判据见 {@link isBranchableTurn}）。
 *
 * <p>未终结时按钮置灰：AI 消息与工具卡片还在流式写入，复制到的是半轮历史。</p>
 */
const canBranch = computed(() =>
  !props.branchDisabledReason && isBranchableTurn(props.turn?.turnId, turnStatus.value));
const branchTitle = computed(() => {
  if (props.branchDisabledReason) return props.branchDisabledReason;
  if (!props.turn?.turnId) return t('chat.branch.unavailable');
  if (!isTerminalTurnStatus(turnStatus.value)) return t('chat.branch.waitUntilIdle');
  return t('chat.branch.action');
});

/** 本条气泡是否已带**本条轮次的终态证据**（判据在 utils/turnRunning，组件只读它）。 */
const terminalEvidence = computed(() => hasTerminalEvidence(props.message));

/**
 * 轮次是否**仍在运行**（权威判据，供「过程框展开态」与「工具条出现时机」共用）。
 *
 * <p>判定顺序（终态 → 实时标记 → 兜底）与每一道守卫的来历都在
 * {@code utils/turnRunning.ts} 的 `resolveTurnRunning` 里，这里只负责喂 props：
 * 它是消息渲染里最贵的一条判据，必须能被逐条单测钉住，而不是埋在模板附近。</p>
 */
const isTurnRunning = computed(() => resolveTurnRunning({
  message: props.message,
  turnStatus: turnStatus.value,
  isSending: props.isSending === true,
  isLastAssistant: props.isLastAssistant === true,
}));

/** 暂停不代表结束；历史残留的待确认工具不能重开已终结轮次。 */
const processIsOngoing = computed(() => props.turn
  ? isActiveTurnStatus(turnStatus.value)
  : props.message.isComplete !== true && isTurnRunning.value);

/** 该助手回答是否已完成会话生成（会话/响应结束时才展示底栏工具栏与状态） */
const isMessageCompleted = computed(() => {
  // 1~6. 权威「仍在运行」判据集中收敛在 isTurnRunning（含思考中 / 显式未完成 / 轮次活跃 /
  //      无状态时的兜底推断 / 仍有工具未收尾）。
  if (isTurnRunning.value) {
    return false;
  }
  // 5. 轮次状态若仍在活跃态，且没有本端收到的终结证据，则不算完成。
  //
  // ⚠️ 只在 **status 明确存在** 时拦截：status 为空（历史行没有轮次摘要）时不能拦 ——
  // 那会把「旧数据 / 老会话」整片挡掉（工具条与收起行为全失效）。历史行的完成性由
  // isTurnRunning 里「已无未收尾工具」放行，不需要在这里再判一次。
  if (turnStatus.value !== '' && isActiveTurnStatus(turnStatus.value) && !terminalEvidence.value) {
    return false;
  }
  // 终态标记不依赖正文或轮次摘要是否已到，运行中的守卫仍须先判断。
  if (isTerminalTurn.value) {
    return true;
  }
  // 7. 纯图片同样是有效回复，不能因正文为空而隐藏底栏。
  return !!(props.message.content || props.message.responseImageUrls?.length || props.message.toolCalls?.length);
});

/** 一切执行终态判定：无论是正常完成（COMPLETED / isComplete 且无在跑动作）、失败还是取消。 */
const isTerminalExecution = computed(() => {
  if (isTerminalTurn.value) return true;
  if (isTerminalTurnStatus(turnStatus.value)) return true;
  if (props.message.isComplete === true && !isTurnRunning.value) return true;
  return isMessageCompleted.value;
});

// 挂起和等待审批仍未结束，不能用实时输出状态决定收起；用户操作后保留其选择。
const processExpansion = ref<boolean | null>(null);
const hasBody = computed(() => Boolean(props.message.content || props.message.responseImageUrls?.length));
/**
 * 最外层收束框显示时机扩大：正文到达后展示，且一切执行终态（无论有无正文）均须展示并支持收束。
 * 仅在执行中且正文尚未到达时保持不显示，让过程内容直接流式铺开。
 */
const showWholeProcessToggle = computed(() => hasBody.value || isTerminalExecution.value);
const wholeProcessExpanded = computed(() => !showWholeProcessToggle.value || (processExpansion.value ?? processIsOngoing.value));
/**
 * 整轮过程收起是否走过渡动画：只有用户手动收起（processExpansion 非 null）才动画，
 * 运行中与执行结束的自动收束直接切态。模板的 `:disabled` 与本处的置位判据共用这一条。
 */
const wholeProcessAnimated = computed(() => processExpansion.value !== null);
/**
 * 收起动画进行中：子树须保持挂载到 CollapseTransition 的 after-leave，
 * 否则收起首帧内部同步卸载会让内容先消失、容器高度再缩到 0，表现为瞬塌。
 * 自动收束（无动画）不置位，子树同步卸载。
 *
 * <p><b>置位/清除</b>：本 watch 置位，after-leave 清除；清不掉时子树保持挂载但 display:none，
 * 下次展开/收起即复位，不影响可见行为。</p>
 */
const wholeProcessLeaving = ref(false);
watch(wholeProcessExpanded, (expanded) => {
  wholeProcessLeaving.value = !expanded && wholeProcessAnimated.value;
});
/** 子树挂载口径：展开即挂载，手动收起挂到动画结束；不得在 setup 期求值整条 computed 链。 */
const wholeProcessRendered = computed(() => wholeProcessExpanded.value || wholeProcessLeaving.value);
const onWholeProcessAfterLeave = (): void => {
  wholeProcessLeaving.value = false;
};
// 整组总览直接合并各段摘要，不再对全部 items 跑第二趟 summarizeProcess（每 token 省一趟）。
const wholeProcessSummary = computed(() => processViews.value.totals);
const wholeProcessStatus = computed(() => formatProcessStatus(wholeProcessSummary.value, { running: 'never' }));
const wholeProcessLabel = computed(() => {
  const ms = execSummary.value ? execSummary.value.elapsedMs : props.message.durationMs;
  if (ms != null && ms > 0) {
    return t('chat.message.workedFor', { duration: formatCompactDuration(ms) });
  }
  return t('chat.message.process');
});


/** 过程折叠区之外的互动卡片（映射为卡片展示数据；启用底部停靠时过滤掉已上浮的非 PLAN 未决卡）。 */
const cardItems = computed<PromptCardEntry[]>(() => {
  const items = processTimeline.value
    .filter(item => item.type === 'prompt_card' && !!item.card)
    .map(item => ({ id: item.id, responseId: item.responseId ?? undefined, card: toPromptCardData(item.card as NonNullable<ProcessTimelineItem['card']>) }));
  return props.dockPendingInteractionCards ? items.filter(entry => !isDockedPendingCardEntry(entry)) : items;
});

/**
 * 「正在等待模型响应」占位是否出现（具名 computed，供后续复用与回归用例覆盖）。
 *
 * <p><b>窗口语义</b>：模型还没吐出任何可见内容。两种形态共用这一条判据 ——
 * ① 请求已发出、首个 token 还没到（过程区为空，占位落在过程折叠内容里）；
 * ② 工具已经跑完、下一轮首个 token 还没到（过程区只剩一条折叠标题，占位顶在段标题上）。</p>
 *
 * <p>判据本身收敛在 {@link resolveAwaitModelResponse} 里（纯函数，可逐条单测），
 * 这里只负责把组件既有的派生值喂进去：`isTurnRunning` / `processIsOngoing` / `hasPendingTool`
 * 全部复用既有体系，不另起一套「轮次是否还在跑」的判定。</p>
 */
const awaitModelResponse = computed(() => resolveAwaitModelResponse({
  isThinking: props.message.isThinking,
  content: props.message.content,
  isTurnRunning: isTurnRunning.value,
  processIsOngoing: processIsOngoing.value,
  hasPendingTool: hasPendingTool(props.message.toolCalls),
  isComplete: props.message.isComplete,
  failed: props.message.failed,
  cancelled: props.message.cancelled,
  isSuspended: props.message.isSuspended,
  hasModelRetry: !!props.message.modelRetry
}));

/**
 * 空窗占位落在哪一段：判据为真时返回该段在 `processViews.parts` 里的下标，为假时返回 -1。
 *
 * <p>三条约束缺一不可，都是「这一行到底是什么」的问题：</p>
 * <ol>
 *   <li><b>只取最后一段</b> —— 空窗说的是「刚跑完的那段之后」，只有最新一段代表此刻；</li>
 *   <li><b>该段仍在增长（mode === live）</b> —— 已被后续文本收尾的旧段展示的是整段概览，
 *       拿等待文案盖掉它是丢信息，而不是「那一行原地变成占位」；</li>
 *   <li><b>段内没有任何在跑的步骤</b> —— 思考 token 还在流、工具还在调时，模型正在产出，
 *       此刻的真实状态是「在动」而不是「在等」，替换成等待文案就是误报。</li>
 * </ol>
 *
 * <p>这三条只决定「替换哪一行」，判据本身仍是 `resolveAwaitModelResponse` 的 7 条守卫，
 * 一条都没动。</p>
 */
const awaitModelSegmentIndex = computed(() => {
  if (!awaitModelResponse.value) return -1;
  const parts = processViews.value.parts;
  for (let index = parts.length - 1; index >= 0; index -= 1) {
    const part = parts[index];
    if (!part || part.kind !== 'segment') continue;
    const isGrowing = part.mode === 'live';
    const idle = part.summary.runningCount === 0 && part.summary.pendingCount === 0;
    return isGrowing && idle ? index : -1;
  }
  return -1;
});

/** 本条消息所属回答组的轮次信息（权威来源）；null = 无轮次，不伪造统计。 */
const execSummary = computed(() => props.turn ?? null);

/**
 * 是否展示本组的执行元信息（用量/耗时）。
 * 仅组尾展示一次；实时流在摘要尚未写入会话表时，用气泡自带统计即时展示。
 * 旧数据（无摘要且无自带统计）一律隐藏，不显示成 0。
 */
const showExecutionMeta = computed(() => {
  if (props.isGroupTail === false) return false;
  if (execSummary.value) return true;
  return props.message.tokenInfo != null || props.message.tokens != null || (props.message.durationMs ?? 0) > 0;
});

const displayDuration = computed(() => {
  const e = execSummary.value;
  if (e) {
    // elapsedMs 为 null（startedAt 缺失）→ 暂无统计，绝不当 0
    return formatDurationOrPlaceholder(e.elapsedMs);
  }
  // 实时流：本组摘要尚未写入会话表时，用气泡自带耗时兜底；都缺失则「暂无统计」
  return formatDurationOrPlaceholder(props.message.durationMs);
});

const tokenUsage = computed(() => resolveTokenUsage(execSummary.value, props.message));
// 轮次提示单独成列：保留输入、外部代理会话重建等，成功轮次也要显示。
const turnNotices = computed(() => {
  const notice = execSummary.value?.notice || '';
  return notice.split('\n').map(line => line.trim()).filter(Boolean);
});
/**
 * 执行状态展示（仅摘要存在时展示）；进行中/失败/终态用不同配色，失败附带原因全文。
 *
 * <p><b>状态读 {@link turnStatus} 这条唯一判据，不读摘要自己的 {@code status}</b>：摘要只由
 * HTTP 回查刷新，而回查会被执行状态切换作废 —— 待发送队列接力时 IDLE / RUNNING 在毫秒内
 * 相继到达，那次回查正好被作废，于是「上一轮刚结束」的统计栏会一直停在「执行中」，
 * 而气泡早就从终态事件拿到了 COMPLETED。摘要只提供它独有的字段（失败原因）。</p>
 */
const execStatusMeta = computed(() => {
  const e = execSummary.value;
  if (!e) return null;
  const status = toTurnStatus(turnStatus.value) ?? e.status;
  const failed = isFailedTurnStatus(status);
  return {
    text: turnStatusLabel(status),
    running: isActiveTurnStatus(status),
    failed,
    errorReason: failed ? (e.errorReason || '').trim() : ''
  };
});

/**
 * 整条回答唯一的终态说明行：已取消 / 失败原因。
 *
 * <p>优先读权威轮次摘要的 {@code errorReason}，摘要未到前回退到实时流的 {@code sendError}，
 * 判定本身在 {@link resolveExecutionNotice}，模板只负责渲染。</p>
 */
const executionNotice = computed(() => {
  const reason = execStatusMeta.value?.errorReason
    || (props.message.sendError || '').trim();
  return resolveExecutionNotice({
    status: turnStatus.value,
    cancelled: props.message.cancelled === true,
    failed: props.message.failed === true,
    errorReason: reason
  });
});

const displayTime = computed(() => {
  // 「开始时间」取轮次摘要的 startedAt：历史投影给气泡的 timestamp 是 Date.now() 兜底，
  // 不是真实发送时间；有摘要就一律用权威值，用户气泡与底栏因此显示同一个时刻。
  const startedAt = props.turn?.startedAt;
  const value = startedAt ? new Date(startedAt) : new Date(props.message.timestamp);
  return Number.isNaN(value.getTime()) ? '' : value.toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' });
});


const copyContent = () => {
  void copyContentRaw(props.message.content);
};

/**
 * 正文「思考中且未在探索」判定。
 *
 * <p>抽成 computed 的唯一理由是它**被两处引用**（外层 v-if 与默认渲染器的 is-thinking），
 * 原来两处各写一遍同样的表达式；表达式逐字照抄，只换载体，不改语义。</p>
 */
const bodyIsThinking = computed(() => !!props.message.isThinking && !props.message.isExploring);

/** 正文是否出现：把原 v-if 的行内条件收敛成单一事实来源；旧数据合成气泡的报错副本不画进正文区。 */
const bodyVisible = computed(() => (!props.message.failureNoticeBody && !!props.message.content)
  || !!props.message.responseImageUrls?.length
  || (bodyIsThinking.value && processParts.value.length === 0));

/**
 * 正文插槽 props：只暴露渲染正文必需的 3 项。
 * 用 computed 包一层而不是普通对象：`message` 是 props，消息流式更新时必须跟着变。
 */
const userBodySlotProps = computed<ChatMessageUserBodySlotProps>(() => ({
  message: props.message,
  isDark: isDark.value,
  parsedText: userMessageText.value,
  documents: userMessageDocuments.value,
  attachments: userAttachments.value,
  imageUrls: userImageUrls.value,
  displayTime: displayTime.value,
  copied: copied.value,
  canResend: Boolean(props.canResend),
  resendTitle: resendTitle.value,
  copyContent,
  onResendUnsent: () => emit('resendUnsent', props.message.id),
  onEditResend: () => emit('editResend', props.message),
  onPreviewImage: openImagePreview,
  onPreviewDocument: openUserDocumentPreview,
}));

/**
 * 用户气泡装饰插槽 props（hoc）。
 *
 * <p>只给「要不要加装饰」的判断依据：正文渲染与动作回调在 `userBody` 插槽，
 * 这里再多给一份就成了两个渲染入口。</p>
 */
const userBubbleSlotProps = computed<ChatMessageUserBubbleSlotProps>(() => ({
  message: props.message,
  isDark: isDark.value,
  hasImages: userImageUrls.value.length > 0,
  hasDocuments: userMessageDocuments.value.length > 0,
  hasAttachments: userAttachments.value.length > 0,
  hasText: userHasTextPart.value,
}));

const bodySlotProps = computed<ChatMessageBodySlotProps>(() => ({
  message: props.message,
  isDark: isDark.value,
  isThinking: bodyIsThinking.value
}));

/**
 * 操作区插槽 props：11 项全部来自组件内既有派生值，消费者不需要（也不允许）重算。
 *
 * <p>`turn` 用 `props.turn ?? null` 归一：外层可能传 `undefined`，而契约里 null 表示「无轮次」，
 * 两者混用会让消费者写出两种判空分支。</p>
 */
const actionsSlotProps = computed<ChatMessageActionsSlotProps>(() => ({
  message: props.message,
  isDark: isDark.value,
  isMessageCompleted: isMessageCompleted.value,
  execStatusMeta: execStatusMeta.value,
  showExecutionMeta: showExecutionMeta.value,
  tokenUsage: tokenUsage.value,
  turn: props.turn ?? null,
  displayDuration: displayDuration.value,
  displayTime: displayTime.value,
  copied: copied.value,
  copyContent,
  // 与 copyContent 共用同一个 useCopyFeedback 实例：反馈状态同源，替换实现不会出现「复制了但提示不亮」。
  copyText: copyContentRaw,
  onBranch: () => {
    const turnId = props.turn?.turnId;
    if (turnId) emit('branch', turnId);
  },
  canBranch: canBranch.value,
  branchTitle: branchTitle.value
}));


/**
 * 用户消息图片的放大预览状态：null = 未打开。
 *
 * <p>受控状态归本组件，{@code ImageLightbox} 只发 `close`。这里不用 `window.open`：
 * 桌面端 WebView 里 data:/blob: 图片不能新开外部空白窗口。</p>
 */
const previewImage = ref<{url: string; name: string} | null>(null);

const openImagePreview = (url: string, index: number): void => {
  previewImage.value = {url, name: t('chat.message.userUploadIndex', {index: index + 1})};
};

const openNamedImagePreview = (url: string, name: string): void => {
  previewImage.value = {url, name};
};

const closeImagePreview = (): void => {
  previewImage.value = null;
};
</script>

<style scoped>
/* 淡入淡出过渡 */
.context-compact-fade-enter-active,
.context-compact-fade-leave-active {
  transition: opacity 0.35s ease, transform 0.35s ease;
}
.context-compact-fade-enter-from,
.context-compact-fade-leave-to {
  opacity: 0;
  transform: translateY(-4px);
}

/* 高亮在循环两端都位于文字外，复位时不会闪回或滞留在右侧。 */
.context-compact-shimmer-text {
  background: linear-gradient(
    90deg,
    var(--lx-text-muted) 40%,
    var(--lx-text-primary) 50%,
    var(--lx-text-muted) 60%
  );
  background-size: 300% 100%;
  background-clip: text;
  -webkit-background-clip: text;
  -webkit-text-fill-color: transparent;
  animation: context-shimmer-text 2.2s linear infinite;
}

@keyframes context-shimmer-text {
  0% {
    background-position: 100% 0;
  }
  100% {
    background-position: 0% 0;
  }
}

</style>
