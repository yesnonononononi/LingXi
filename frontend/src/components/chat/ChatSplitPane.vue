<script setup lang="ts">
/**
 * 会话拆分分屏：把一条**已存在的会话**渲染成一个独立面板，与主视图并排（向右）或上下（向下）。
 *
 * <p>面板是完整会话视图（消息列表 + 输入区 + 停止生成），不是只读快照：事件流、发送、卡片决策都走
 * {@link useSessionPaneChat} 这一份与侧栏对话共用的内核，所以两个分屏可以各跑各的会话、互不打断。</p>
 *
 * <p>分屏数量、宽度与分屏会话都由宿主（{@code ChatView}）决定，本组件只管「一条会话 + 一个关闭出口」，
 * 不持有任何跨分屏的状态。</p>
 */
import {computed, onBeforeUnmount, provide, ref, watch} from 'vue';
import ChatMessageList from './ChatMessageList.vue';
import UserMessageHistoryRail from './UserMessageHistoryRail.vue';
import ChatInputArea from './ChatInputArea.vue';
import ChatResendDialog from './ChatResendDialog.vue';
import SessionConnectionNotice from './SessionConnectionNotice.vue';
import TaskProgressDock from './TaskProgressDock.vue';
import TeamModal from './TeamModal.vue';
import TokenAuditPanel from './TokenAuditPanel.vue';
import TurnFileChangePanel from './TurnFileChangePanel.vue';
import LxMarqueeText from '../common/LxMarqueeText.vue';
import {useSessionPaneChat} from '../../views/chat/useSessionPaneChat';
import {registerSplitPaneDraft} from '../../views/chat/splitPaneDraftHandover';
import {useReasoningEffort} from '../../composables/useReasoningEffort';
import {useContextWindow} from '../../composables/useContextWindow';
import {provideChatInputFocus} from '../../composables/useChatInputFocus';
import {useUserConfigStore} from '../../stores/userConfigStore';
import {useChatCollaboration} from '../../composables/useChatCollaboration';
import {useExecutionBindingLock} from '../../composables/useExecutionBindingLock';
import {isPersistedSessionId} from '../../utils/ids';
import {ANSWER_CHOICES_KEY, DECIDE_TOOL_CALL_KEY} from '../../types/toolDecision';
import type {ChatInputCommands} from '../../types/chatInputCommands';
import type {DraftImageRef, SessionAttachmentRef} from '../../services/draft';
import type {AgentPermissionMode, ModelConfig} from '../../types/chat';
import type {ChatInputSchema} from '../../types/chatInputSchema';
import {t} from '../../i18n';

const props = withDefaults(defineProps<{
  /** 本条分屏渲染的会话 id（宿主决定，切换由宿主换 key 或改此值）。 */
  sessionId: string;
  /**
   * 宿主会话列表里的标题（侧栏改名 / 模型回填命名会即时更新它）。
   *
   * <p>分屏自己那份会话实体只在打开那一刻拉一次，不接这个口的话标题会停在旧名字上。</p>
   */
  sessionTitle?: string;
  /** 所属工作区的展示项目名：按「项目名 / 会话名」与主视图顶栏对齐，未绑定工作区时为空。 */
  projectName?: string;
  /** 所属工作区的本地目录：用于分屏内改动清单读取当前分支 Git 状态。 */
  workspaceDir?: string | null;
  isDark?: boolean;
  /** 模型清单由宿主下发，避免每个分屏各拉一次同一份全局配置。 */
  models?: ModelConfig[];
  /**
   * 是否留出顶栏条带的高度。
   *
   * <p>只有与主分屏同一行的分屏上方才有那条 36px 的窗口条带；下方各行本就排在第一行之下，
   * 再留就是白白多一跳空白。</p>
   */
  titlebarInset?: boolean;
}>(), {
  titlebarInset: true,
});

const emit = defineEmits<{
  (e: 'close'): void;
  /** 分叉会话：新会话归主视图（侧栏与主视图会话列表都在那里），本面板只上报。 */
  (e: 'branch', turnId: string): void;
  /** 宿主级入口：这些弹窗/面板属于整页（不属任何会话），分屏只转发，不自己造一份。 */
  (e: 'openSettings'): void;
  (e: 'openSettingsTab', tab: string): void;
  (e: 'openModelEditor'): void;
  (e: 'openScheduledTasks'): void;
  /** 侧栏对话以本分屏的会话为来源打开（来源随面板，不跟主视图）。 */
  (e: 'openSideChat'): void;
}>();

/** 消息容器：滚动跟随与分页补偿都由它驱动（与主视图同一个组合式）。 */
const messagesContainerRef = ref<InstanceType<typeof ChatMessageList> | null>(null);
/** 输入区命令面：草稿的正文与附件只经它读写（面板不另存第二份）。 */
const inputAreaRef = ref<ChatInputCommands | null>(null);

const userConfig = useUserConfigStore();
const {reasoningEffort, reasoningEffortPending, handleUpdateReasoningEffort} = useReasoningEffort();
const {contextWindow, contextWindowPending, handleUpdateContextWindow} = useContextWindow();

const isExternalAgent = ref(false);
const externalForkSupported = ref<boolean | null>(null);

const {
  current,
  messages,
  displayedMessages,
  messageTurnMap,
  lastAssistantIndex,
  lastTurnId,
  lastTurnFileEditCount,
  loading,
  loadError,
  contextUsage,
  backgroundTasks,
  checklist,
  subAgents,
  executing,
  streamHealthState,
  isSending,
  isCompacting,
  handleSendMessage,
  handleResendUnsent,
  handleStopGeneration,
  handleCompactContext,
  handleExportSession,
  executionControls,
  pausedActions,
  pauseControl,
  uploadImage,
  deleteImage,
  uploadAttachment,
  decideToolCall,
  answerChoices,
  isLoadingMoreHistory,
  historyLoadError,
  handleLoadMoreHistory,
  handleRetryLoadMoreHistory,
  shouldAutoScroll,
  isNearBottom,
  handleMessagesScroll,
  handleMessagesWheel,
  handleTouchStart,
  handleTouchMove,
  handleScrollToBottomClick,
  outlineHighlightId,
  userMessageRevision,
  clearOutlineHighlight,
  handleJumpToUserMessage,
  reconnectStream,
  saveDraftNow,
  applyExecutionBinding,
  loadSession,
  clearSession,
} = useSessionPaneChat({
  messagesContainerRef,
  inputCommands: () => inputAreaRef.value,
  isExternalAgent,
});

const isTokenAuditOpen = ref(false);
const isChangeListOpen = ref(false);

/** 改动清单与用量审计共用右上角浮层锚点，打开其中一个时收起另一个（与主视图同口径）。 */
const toggleTokenAudit = (): void => {
  isTokenAuditOpen.value = !isTokenAuditOpen.value;
  if (isTokenAuditOpen.value) isChangeListOpen.value = false;
};

const toggleChangeList = (): void => {
  isChangeListOpen.value = !isChangeListOpen.value;
  if (isChangeListOpen.value) isTokenAuditOpen.value = false;
};

/** 会话与分屏绑定：宿主换会话时重载，卸载前把订阅与本地实体一并收掉。 */
let disposeDraftHandover: (() => void) | null = null;
watch(() => props.sessionId, (id) => {
  isTokenAuditOpen.value = false;
  isChangeListOpen.value = false;
  // 主视图切到本分屏的会话前，先让这里把草稿落盘（否则主视图读到的是旧草稿）。
  disposeDraftHandover?.();
  disposeDraftHandover = null;
  if (!id) {
    clearSession();
    return;
  }
  disposeDraftHandover = registerSplitPaneDraft(id, () => saveDraftNow());
  void loadSession(id);
}, {immediate: true});

onBeforeUnmount(() => { disposeDraftHandover?.(); });

// 卡片决策能力注入给深层卡片组件（与主视图同一套 key，卡片不必知道自己在哪个面板）。
provide(DECIDE_TOOL_CALL_KEY, decideToolCall);
provide(ANSWER_CHOICES_KEY, answerChoices);
// 「去聊天里说」落点在本分屏的输入区：不覆盖的话卡片会拿着主视图的聚焦回调去抢主输入框。
provideChatInputFocus(() => inputAreaRef.value?.focusInput?.());

/** 执行绑定的锁定判据：会话运行中（含挂起）或提交在途，与主视图共用同一份。 */
const bindingLock = useExecutionBindingLock({
  session: () => current.value ?? undefined,
  isSubmitting: () => isSending.value,
});

/**
 * 输入区的协作身份：展示值均从会话行派生（不存本地副本），改值走会话写接口。
 *
 * <p>不接这一块的话输入区既没徽标、也换不了执行体 —— 界面说的身份与实际执行的对不上。</p>
 */
const {
  selectedTeamId,
  selectedAgentId,
  bindingLocked,
  handleUpdateTeam,
  handleUpdateAgent,
  isTeamModalOpen,
  openTeamModal,
  closeTeamModal,
  handleTeamCreated,
} = useChatCollaboration({
  sessionId: () => {
    const session = current.value;
    return session && isPersistedSessionId(session.id) ? session.id : null;
  },
  session: () => current.value ?? undefined,
  bindingLocked: () => bindingLock.bindingLocked.value,
  apply: applyExecutionBinding,
});

const accessMode = computed(() => userConfig.permissionMode);
const title = computed<string>(() =>
  props.sessionTitle?.trim() || current.value?.title?.trim() || t('chat.sidebar.newSession')
);

/** 权限档位是内置默认智能体的全局设置（与安全中心同一处真源），不按会话分开。 */
const handleUpdateAccessMode = (mode: AgentPermissionMode): void => {
  void userConfig.patch('permissionMode', mode, {});
};

/**
 * 分屏不提供的斜杠命令：`/goal` 依赖草稿会话与主视图目标态，分屏不展示目标徽标。
 * 菜单里不列，手打回车也拦下，避免「点了没反应」。
 */
const UNAVAILABLE_COMMANDS = ['goal'] as const;

const handleUpdateModel = (modelId: string | number) => {
  // 与主视图同一口径：模型是全局配置（user_configs），这里改它等于改「本实例选中的模型」。
  if (modelId === null || modelId === undefined || modelId === '') return;
  const id = String(modelId);
  void userConfig.patch('modelId', id, {modelId: id});
};

const handleRetryLoad = (): void => {
  if (props.sessionId) void loadSession(props.sessionId);
};

const handleInputSend = (
  text: string,
  plan: boolean,
  _teamId?: string | number | null,
  _agentId?: string | number | null,
  images?: DraftImageRef[],
  attachments?: SessionAttachmentRef[],
  inputSchemas?: ChatInputSchema[],
) => {
  void handleSendMessage(text, plan, images ?? [], attachments ?? [], inputSchemas ?? []);
};
</script>

<template>
  <section
    data-testid="chat-split-pane"
    :class="[
      'relative flex min-h-0 min-w-0 flex-1 flex-col overflow-hidden',
      titlebarInset ? 'lx-titlebar-inset' : '',
      isDark ? 'text-lx-primary-soft' : 'text-lx-primary'
    ]"
  >
    <!-- 横条与主视图同高（44px）：并排时分屏的头不会比主随手矮一截 -->
    <header
      data-testid="chat-split-pane-header"
      class="flex h-11 shrink-0 items-center justify-between gap-3 px-4"
    >
      <div class="flex min-w-0 flex-1 items-center gap-2.5">
        <div class="flex min-w-0 items-center gap-2">
          <template v-if="projectName">
            <span
              data-testid="chat-split-pane-project-name"
              class="max-w-[180px] shrink-0 truncate text-sm font-medium text-lx-primary select-none"
              :title="projectName"
            >{{ projectName }}</span>
            <span
              class="shrink-0 text-sm text-lx-muted/70 select-none"
              aria-hidden="true"
            >/</span>
          </template>
          <h2
            data-testid="chat-split-pane-title"
            class="min-w-0 text-sm font-medium"
            :title="title"
          >
            <LxMarqueeText :text="title" class="w-fit max-w-full" />
          </h2>
        </div>
      </div>
      <div class="flex shrink-0 items-center gap-0.5">
        <button
          v-if="current?.id != null"
          type="button"
          data-testid="split-pane-file-change-entry"
          :aria-label="t('chat.changeList.open')"
          :title="t('chat.changeList.open')"
          :aria-expanded="isChangeListOpen"
          class="inline-flex cursor-pointer items-center gap-1.5 rounded-lg px-2.5 py-1.5 text-xs font-medium transition-colors"
          :class="isChangeListOpen ? 'bg-lx-surface-active/80 dark:bg-lx-surface-elevated text-lx-primary' : 'text-lx-tertiary hover:bg-lx-surface-sunken/90 hover:text-lx-primary dark:hover:bg-lx-surface-elevated/90 dark:hover:text-lx-primary-soft'"
          @click="toggleChangeList"
        >
          <svg class="h-3.5 w-3.5 opacity-75" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true">
            <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M6 3h8l4 4v14H6z" />
            <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M14 3v4h4M9.5 12h5M9.5 16h3" />
          </svg>
          <span>{{ t('chat.changeList.title') }}</span>
        </button>
        <button
          v-if="current?.id != null"
          type="button"
          data-testid="split-pane-token-audit-entry"
          :aria-label="t('chat.tokenAudit.open')"
          :title="t('chat.tokenAudit.open')"
          :aria-expanded="isTokenAuditOpen"
          class="inline-flex cursor-pointer items-center gap-1.5 rounded-lg px-2.5 py-1.5 text-xs font-medium transition-colors"
          :class="isTokenAuditOpen ? 'bg-lx-surface-active/80 dark:bg-lx-surface-elevated text-lx-primary' : 'text-lx-tertiary hover:bg-lx-surface-sunken/90 hover:text-lx-primary dark:hover:bg-lx-surface-elevated/90 dark:hover:text-lx-primary-soft'"
          @click="toggleTokenAudit"
        >
          <svg class="h-3.5 w-3.5 opacity-75" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true">
            <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M10.5 6a7.5 7.5 0 1 0 7.5 7.5h-7.5V6Z" />
            <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M13.5 10.5H21A7.5 7.5 0 0 0 13.5 3v7.5Z" />
          </svg>
          <span>{{ t('chat.tokenAudit.title') }}</span>
        </button>
        <button
          type="button"
          data-testid="chat-split-pane-close"
          :aria-label="t('chat.splitPane.close')"
          :title="t('chat.splitPane.close')"
          class="inline-flex h-8 w-8 shrink-0 cursor-pointer items-center justify-center rounded-lg text-lx-tertiary transition-colors hover:bg-lx-surface-sunken/90 hover:text-lx-primary dark:hover:bg-lx-surface-elevated/90"
          @click="emit('close')"
        >
          <svg class="h-4 w-4" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true">
            <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M6 6l12 12M18 6L6 18" />
          </svg>
        </button>
      </div>
    </header>

    <TokenAuditPanel
      v-if="current?.id != null"
      v-model:open="isTokenAuditOpen"
      :sessionId="current.id"
      :executing="executing"
      :titlebarInset="titlebarInset"
    />

    <TurnFileChangePanel
      v-if="current?.id != null"
      v-model:open="isChangeListOpen"
      :turnId="lastTurnId"
      :sessionId="current.id"
      :workspaceDir="workspaceDir"
      :editRevision="lastTurnFileEditCount"
      :executing="executing"
      :titlebarInset="titlebarInset"
    />

    <SessionConnectionNotice :state="streamHealthState" @reconnect="reconnectStream" />

    <!-- 失败态：可见失败 + 重试（区别于「确实为空」） -->
    <div
      v-if="loadError"
      data-testid="chat-split-pane-error"
      :class="['flex shrink-0 items-center justify-between gap-2 border-b px-4 py-2 text-xs', isDark ? 'border-lx-danger/60 bg-lx-danger/40 text-lx-danger' : 'border-lx-danger-soft bg-lx-danger-soft text-lx-danger']"
      role="alert"
    >
      <span class="min-w-0 truncate">{{ loadError }}</span>
      <button
        type="button"
        :class="['shrink-0 cursor-pointer rounded-lg border px-2.5 py-1 text-xs font-medium transition', isDark ? 'border-lx-danger text-lx-danger hover:bg-lx-danger/30' : 'border-lx-danger-soft text-lx-danger hover:bg-lx-danger-soft']"
        @click="handleRetryLoad"
      >{{ t('common.retry') }}</button>
    </div>

    <!-- 正文：与主会话共用同一个消息渲染组件 -->
    <div class="relative flex min-h-0 flex-1 flex-col overflow-hidden">
      <ChatMessageList
        ref="messagesContainerRef"
        :messages="displayedMessages"
        :turnMap="messageTurnMap"
        :sessionId="current?.id"
        :isDark="isDark"
        :isSending="isSending"
        :isLoading="loading && !messages.length"
        :loadingText="t('chat.splitPane.loading')"
        :historyLoadError="historyLoadError"
        :hasMore="!loading && !!current?.hasMoreMessages"
        :isLoadingMore="isLoadingMoreHistory"
        :lastAssistantIndex="lastAssistantIndex"
        :allowResend="executionControls.canResend.value"
        :resendDisabledReason="isExternalAgent ? t('chat.controls.externalResendUnsupported') : undefined"
        :isExternalAgent="isExternalAgent"
        :externalForkSupported="externalForkSupported"
        :followBottom="shouldAutoScroll"
        @load="handleLoadMoreHistory"
        @retryHistoryLoad="handleRetryLoadMoreHistory"
        @scroll="handleMessagesScroll"
        @wheel.passive="handleMessagesWheel"
        @touchstart.passive="handleTouchStart"
        @touchmove.passive="handleTouchMove"
        @editResend="executionControls.edit"
        @resendUnsent="handleResendUnsent"
        @branch="emit('branch', $event)"
      />

      <!-- 分屏消息区右侧极简刻度轨道（与主视图共用 useSessionCore 定位与高亮状态） -->
      <UserMessageHistoryRail
        :sessionId="current?.id"
        :hasMessages="messages.length > 0 && !loading"
        :userMessageRevision="userMessageRevision"
        :activeMessageId="outlineHighlightId"
        @selectMessage="handleJumpToUserMessage"
        @closeHighlight="clearOutlineHighlight"
      />

      <transition
        enter-active-class="transition-all duration-200 ease-out"
        enter-from-class="opacity-0 translate-y-3"
        enter-to-class="opacity-100 translate-y-0"
        leave-active-class="transition-all duration-150 ease-in"
        leave-from-class="opacity-100 translate-y-0"
        leave-to-class="opacity-0 translate-y-3"
      >
        <div v-if="!isNearBottom && messages.length" class="absolute bottom-4 right-6 z-20">
          <button
            type="button"
            :class="[
              'flex cursor-pointer items-center gap-2 rounded-full border px-3 py-1.5 text-xs font-medium shadow-lg backdrop-blur-md transition-all hover:scale-105 active:scale-95 select-none',
              isDark
                ? 'border-lx-border-subtle bg-lx-surface/90 text-lx-secondary hover:bg-lx-surface-elevated shadow-lx-2 hover:text-lx-primary'
                : 'border-lx-accent-soft/80 bg-lx-surface-hover text-lx-accent hover:bg-lx-accent-soft/80 shadow-lx-1'
            ]"
            :title="t('chat.message.backToBottom')"
            @click="handleScrollToBottomClick"
          >{{ t('chat.message.backToBottom') }}</button>
        </div>
      </transition>
    </div>

    <!-- 任务进度胶囊：与主视图同一组（后台任务 / 清单 / 团队协作）。分屏没有右侧轨迹面板，
         任务输出就地展开（inline），成员点击也不跳转 —— 胶囊只呈现成员与状态。 -->
    <TaskProgressDock
      :background="backgroundTasks"
      :checklist="checklist"
      :subAgents="subAgents"
      :executing="executing"
      :isDark="isDark"
      background-output="inline"
    />

    <!-- 输入区：独立实例（草稿与附件绑本分屏的会话 id，不与主输入区共用） -->
    <div class="w-full shrink-0 px-4 pb-4">
      <ChatInputArea
        ref="inputAreaRef"
        :isSending="isSending"
        :isCompacting="isCompacting"
        :pausedActions="pausedActions"
        :pauseControl="pauseControl"
        :uploadDraftImage="uploadImage"
        :deleteDraftImage="deleteImage"
        :uploadAttachment="uploadAttachment"
        :isDark="isDark"
        :contextUsage="contextUsage"
        :models="models"
        :selectedModelId="userConfig.modelId ?? undefined"
        :defaultModelId="userConfig.modelId ?? null"
        :accessMode="accessMode"
        :envType="userConfig.envType"
        :reasoningEffort="reasoningEffort"
        :reasoningEffortPending="reasoningEffortPending"
        :contextWindow="contextWindow"
        :contextWindowPending="contextWindowPending"
        :hiddenCommands="UNAVAILABLE_COMMANDS"
        :hasActiveSession="!!current?.id"
        :sessionId="current?.id"
        :selectedTeamId="selectedTeamId"
        :bindingLocked="bindingLocked"
        :sessionIsDraft="current?.isDraft === true"
        :selectedAgentId="selectedAgentId"
        @sendMessage="handleInputSend"
        @compactContext="handleCompactContext"
        @exportSession="handleExportSession"
        @stopGeneration="handleStopGeneration"
        @updateModel="handleUpdateModel"
        @updateReasoningEffort="handleUpdateReasoningEffort"
        @updateContextWindow="handleUpdateContextWindow"
        @updateAccessMode="handleUpdateAccessMode"
        @updateTeam="handleUpdateTeam"
        @updateAgent="handleUpdateAgent"
        @openTeamModal="openTeamModal"
        @openModelEditor="emit('openModelEditor')"
        @openSettings="emit('openSettings')"
        @openSettingsTab="emit('openSettingsTab', $event)"
        @openScheduledTasks="emit('openScheduledTasks')"
        @openSideChat="emit('openSideChat')"
        @updateExternalAgent="isExternalAgent = $event"
        @updateExternalForkSupported="externalForkSupported = $event"
        @inputBlur="saveDraftNow"
      />
    </div>

    <!-- 编辑并重发弹窗：与主视图同一个组件、同一条重发链路（Teleport 到 body，放在面板内即可） -->
    <ChatResendDialog
      :open="!!executionControls.editTarget.value"
      v-model="executionControls.draft.value"
      :busy="executionControls.resending.value"
      :sessionId="executionControls.editSessionId.value ?? ''"
      :attachments="executionControls.editTarget.value?.attachments ?? []"
      @cancel="executionControls.cancelEdit"
      @submit="executionControls.resend"
    />

    <!-- 新建团队弹窗：与主视图共用同一个弹窗与同一条绑定落库路径 -->
    <TeamModal
      :isOpen="isTeamModalOpen"
      :isDark="isDark"
      :models="models"
      @close="closeTeamModal"
      @created="handleTeamCreated"
    />
  </section>
</template>
