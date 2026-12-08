<script setup lang="ts">
import {computed, onUnmounted, provide, ref} from 'vue';
import ChatMessageList from './ChatMessageList.vue';
import ChatInputArea from './ChatInputArea.vue';
import LxSelect from '../common/LxSelect.vue';
import SessionConnectionNotice from './SessionConnectionNotice.vue';
import SessionContextUsage from './SessionContextUsage.vue';
import {useSideChat} from '../../views/chat/useSideChat';
import {useSidePanelWidthGuard} from '../../composables/useSidePanelWidthGuard';
import {useReasoningEffort} from '../../composables/useReasoningEffort';
import {useUserConfigStore} from '../../stores/userConfigStore';
import {ANSWER_CHOICES_KEY, DECIDE_TOOL_CALL_KEY} from '../../types/toolDecision';
import type {ChatInputCommands} from '../../types/chatInputCommands';
import type {ChatMode} from '../../types/chat';
import type {SelectOption} from '../../types/ui';
import type {DraftImageRef, SessionAttachmentRef} from '../../services/draft';
import {t} from '../../i18n';

/** 默认及最小宽度：侧栏是旁路对话，宽到能读正文即可，别把主会话挤成一条缝。 */
const DEFAULT_PANEL_WIDTH = 420;
const MIN_PANEL_WIDTH = 320;
const WIDTH_STORAGE_KEY = 'lingxi-side-chat-width';

const props = defineProps<{
  /** 来源会话 id（根或子）：侧栏以它的已提交上下文为基架。 */
  sourceSessionId: string;
  /** 来源会话显示名（只用来说明「这份上下文从哪来」）。 */
  sourceTitle?: string;
  /** 来源是否为子会话：仅影响文案，不引入任何父子语义。 */
  sourceIsSubSession?: boolean;
  isDark?: boolean;
}>();

const emit = defineEmits<{(e: 'close'): void}>();

const resolveStoredWidth = (): number => {
  try {
    const raw = localStorage.getItem(WIDTH_STORAGE_KEY);
    const parsed = raw ? parseInt(raw, 10) : NaN;
    if (!Number.isNaN(parsed) && parsed >= MIN_PANEL_WIDTH) return parsed;
  } catch {
    // 存储不可用时按默认宽度，不影响功能
  }
  return DEFAULT_PANEL_WIDTH;
};

const panelWidth = ref(resolveStoredWidth());
const isDragging = ref(false);
const shellRef = ref<HTMLElement | null>(null);
const {clampWidth} = useSidePanelWidthGuard(shellRef, panelWidth, MIN_PANEL_WIDTH);

let startX = 0;
let startWidth = 0;

const onMouseMove = (event: MouseEvent) => {
  if (!isDragging.value) return;
  panelWidth.value = clampWidth(startWidth + (startX - event.clientX));
};

const onMouseUp = () => {
  if (!isDragging.value) return;
  isDragging.value = false;
  document.body.style.cursor = '';
  document.body.style.userSelect = '';
  window.removeEventListener('mousemove', onMouseMove);
  window.removeEventListener('mouseup', onMouseUp);
  try {
    localStorage.setItem(WIDTH_STORAGE_KEY, String(panelWidth.value));
  } catch {
    // 同上：宽度写不进去不影响功能
  }
};

const startResize = (event: MouseEvent) => {
  event.preventDefault();
  isDragging.value = true;
  startX = event.clientX;
  startWidth = panelWidth.value;
  document.body.style.cursor = 'col-resize';
  document.body.style.userSelect = 'none';
  window.addEventListener('mousemove', onMouseMove);
  window.addEventListener('mouseup', onMouseUp);
};

const resetWidth = () => {
  panelWidth.value = DEFAULT_PANEL_WIDTH;
  try {
    localStorage.setItem(WIDTH_STORAGE_KEY, String(DEFAULT_PANEL_WIDTH));
  } catch {
    // 同上
  }
};

onUnmounted(() => {
  window.removeEventListener('mousemove', onMouseMove);
  window.removeEventListener('mouseup', onMouseUp);
  document.body.style.cursor = '';
  document.body.style.userSelect = '';
});

/** 消息容器：滚动跟随与分页补偿都由它驱动（与主视图同一个组合式）。 */
const messagesContainerRef = ref<InstanceType<typeof ChatMessageList> | null>(null);
/** 输入区命令面：草稿的正文与附件只经它读写（面板不另存第二份）。 */
const inputAreaRef = ref<ChatInputCommands | null>(null);

const userConfig = useUserConfigStore();
const {
  reasoningEffort,
  reasoningEffortPending,
  reasoningEffortError,
  handleUpdateReasoningEffort,
} = useReasoningEffort();

const {
  current,
  summaries,
  messages,
  messageTurnMap,
  lastAssistantIndex,
  loading,
  creating,
  deleting,
  loadError,
  contextUsage,
  inheritRound,
  models,
  streamHealthState,
  isSending,
  sendFailureNotice,
  dismissSendFailure,
  handleSendMessage,
  handleStopGeneration,
  uploadImage,
  deleteImage,
  uploadAttachment,
  decideToolCall,
  answerChoices,
  isLoadingMoreHistory,
  historyLoadError,
  handleLoadMoreHistory,
  handleRetryLoadMoreHistory,
  isNearBottom,
  handleMessagesScroll,
  handleMessagesWheel,
  handleTouchStart,
  handleTouchMove,
  handleScrollToBottomClick,
  startNewSession,
  switchTo,
  retryLoad,
  deleteCurrent,
  reconnectStream,
  saveDraftNow,
} = useSideChat({
  sourceSessionId: computed(() => props.sourceSessionId),
  messagesContainerRef,
  inputCommands: () => inputAreaRef.value,
});

// 卡片决策能力注入给深层卡片组件（与主视图同一套 key，卡片不必知道自己在哪个面板）。
provide(DECIDE_TOOL_CALL_KEY, decideToolCall);
provide(ANSWER_CHOICES_KEY, answerChoices);

const sourceLabel = computed(() => props.sourceIsSubSession
  ? t('chat.sideChat.subSessionSource', {name: props.sourceTitle || props.sourceSessionId})
  : t('chat.sideChat.subtitle', {name: props.sourceTitle || props.sourceSessionId}));

/** 切换器当前值：还没有会话时给空串，显示占位项。 */
const activeSummaryId = computed(() => current.value?.id ?? '');

/** 切换器选项：全部侧栏会话（最新在前）。空值不在选项里 —— 由 placeholder 呈现。 */
const summaryOptions = computed<SelectOption<string>[]>(() =>
  summaries.value.map(item => ({label: item.title, value: item.id})),
);

const handleSwitch = (value: string) => {
  if (value) void switchTo(value);
};

const handleUpdateModel = (modelId: string | number) => {
  // 与主视图同一口径：模型是全局配置（user_configs），侧栏改它等于改「本实例选中的模型」。
  if (modelId === null || modelId === undefined || modelId === '') return;
  const id = String(modelId);
  void userConfig.patch('modelId', id, {modelId: id});
};

const handleInputSend = (
  text: string,
  mode: ChatMode,
  _teamId?: string | number | null,
  _agentId?: string | number | null,
  images?: DraftImageRef[],
  attachments?: SessionAttachmentRef[],
) => {
  void handleSendMessage(text, mode, images ?? [], attachments ?? []);
};
</script>

<template>
  <div ref="shellRef" class="relative shrink-0 h-full">
    <aside
      data-testid="side-chat-panel"
      :style="{width: `${panelWidth}px`}"
      :class="[
        'relative shrink-0 border-l flex flex-col h-full z-20 backdrop-blur-md lx-titlebar-inset',
        isDark ? 'bg-lx-panel-surface-strong/95 border-lx-border-subtle text-lx-secondary' : 'bg-lx-canvas-subtle/90 border-lx-border text-lx-primary-soft'
      ]"
    >
      <!-- 左边缘拖拽条：与子代理面板同一种交互（拖动调整、双击复位） -->
      <div
        class="absolute -left-1.5 top-0 bottom-0 w-3 cursor-col-resize z-40 group flex items-center justify-center"
        :title="t('chat.sideChat.resizeTip')"
        @mousedown="startResize"
        @dblclick="resetWidth"
      >
        <div
          class="w-[2px] h-full transition-colors duration-150"
          :class="isDragging ? 'bg-lx-accent shadow-lx-glow-accent' : 'bg-transparent group-hover:bg-lx-accent-hover/80'"
        />
      </div>

      <!-- 头部：标题 + 操作 / 会话切换器 / 一行元信息（来源、共享工作区、继承基准） -->
      <div :class="['px-3 py-2 border-b shrink-0', isDark ? 'border-lx-border-subtle bg-lx-panel-surface-strong/80' : 'border-lx-border/80 bg-lx-surface-hover']">
        <div class="flex items-center gap-1.5">
          <h3 class="shrink-0 text-xs font-semibold">{{ t('chat.sideChat.title') }}</h3>
          <SessionContextUsage :session="current" :isDark="isDark" />
          <div class="min-w-0 flex-1" />
          <div class="flex shrink-0 items-center gap-1">
            <button
              type="button"
              data-testid="side-chat-new"
              class="cursor-pointer rounded-lg border p-1.5 transition disabled:opacity-50 text-lx-muted hover:text-lx-accent"
              :class="isDark ? 'border-lx-border-subtle hover:bg-lx-surface-hover' : 'border-lx-border hover:bg-lx-surface-sunken'"
              :title="t('chat.sideChat.newSession')"
              :aria-label="t('chat.sideChat.newSession')"
              :disabled="creating"
              @click="startNewSession()"
            >
              <svg class="w-3.5 h-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M12 5v14M5 12h14" />
              </svg>
            </button>
            <button
              type="button"
              data-testid="side-chat-delete"
              class="cursor-pointer rounded-lg border p-1.5 transition text-lx-muted hover:text-lx-danger disabled:opacity-50"
              :class="isDark ? 'border-lx-border-subtle hover:bg-lx-surface-hover' : 'border-lx-border hover:bg-lx-surface-sunken'"
              :title="t('chat.sideChat.delete')"
              :disabled="!current || deleting"
              @click="deleteCurrent()"
            >
              <svg class="w-3.5 h-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M5 7h14M10 7V5h4v2M7 7l1 12h8l1-12M10 11v5M14 11v5" />
              </svg>
            </button>
            <button
              type="button"
              data-testid="side-chat-close"
              class="cursor-pointer rounded-lg border p-1.5 transition text-lx-muted hover:text-lx-accent"
              :class="isDark ? 'border-lx-border-subtle hover:bg-lx-surface-hover' : 'border-lx-border hover:bg-lx-surface-sunken'"
              :title="t('chat.sideChat.close')"
              @click="emit('close')"
            >
              <svg class="w-3.5 h-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M9 5l7 7-7 7" />
              </svg>
            </button>
          </div>
        </div>

        <!-- 会话切换器：标签只作 aria-label，视觉上靠下拉框自身语义就够 -->
        <div class="mt-1.5">
          <LxSelect
            id="side-chat-switcher"
            data-testid="side-chat-switcher"
            :modelValue="activeSummaryId"
            :options="summaryOptions"
            :label="t('chat.sideChat.listLabel')"
            :placeholder="loading ? t('chat.sideChat.loading') : t('chat.sideChat.noSession')"
            :emptyText="t('chat.sideChat.noSession')"
            :isDark="isDark"
            :disabled="!summaries.length"
            @change="handleSwitch"
          />
        </div>

        <!--
          元信息压成一行：来源 / 共享工作区 / 继承基准。
          完整解释放 title，面板里只留关键词，避免三行提示抢掉正文的注意力。
        -->
        <div
          class="mt-1 flex min-w-0 items-center gap-1 text-lx-fs-sm"
          :class="isDark ? 'text-lx-tertiary' : 'text-lx-muted'"
        >
          <span class="min-w-0 truncate" :title="sourceLabel">{{ sourceLabel }}</span>
          <span aria-hidden="true" class="shrink-0 opacity-40">·</span>
          <span
            data-testid="side-chat-shared-workspace"
            class="shrink-0 cursor-default text-lx-warning"
            :title="t('chat.sideChat.sharedWorkspace')"
          >{{ t('chat.sideChat.sharedWorkspaceShort') }}</span>
          <template v-if="inheritRound !== null">
            <span aria-hidden="true" class="shrink-0 opacity-40">·</span>
            <span
              data-testid="side-chat-inherit-round"
              class="shrink-0 cursor-default"
              :title="t('chat.sideChat.inheritLiveRound', {round: inheritRound})"
            >{{ t('chat.sideChat.inheritLiveRoundShort', {round: inheritRound}) }}</span>
          </template>
        </div>
      </div>

      <SessionConnectionNotice :state="streamHealthState" @reconnect="reconnectStream" />

      <!-- 失败态：可见失败 + 重试（区别于「确实为空」） -->
      <div
        v-if="loadError"
        :class="['shrink-0 border-b px-3 py-1.5 text-lx-fs-sm', isDark ? 'border-lx-border-subtle bg-lx-danger/30 text-lx-danger' : 'border-lx-border-faint bg-lx-danger-soft text-lx-danger']"
        role="alert"
      >
        <span>{{ loadError }}</span>
        <button class="ml-2 cursor-pointer underline" @click="retryLoad()">{{ t('common.retry') }}</button>
      </div>

      <!-- 正文：与主会话共用同一个消息渲染组件 -->
      <div class="relative flex min-h-0 flex-1 flex-col overflow-hidden">
        <ChatMessageList
          ref="messagesContainerRef"
          data-testid="side-chat-messages"
          :messages="messages"
          :turnMap="messageTurnMap"
          :sessionId="current?.id"
          :isDark="isDark"
          :isSending="isSending"
          :isLoading="loading && !messages.length"
          :loadingText="t('chat.sideChat.loading')"
          :historyLoadError="historyLoadError"
          :hasMore="!loading && !!current?.hasMoreMessages"
          :isLoadingMore="isLoadingMoreHistory"
          :lastAssistantIndex="lastAssistantIndex"
          @load="handleLoadMoreHistory"
          @retryHistoryLoad="handleRetryLoadMoreHistory"
          @scroll="handleMessagesScroll"
          @wheel.passive="handleMessagesWheel"
          @touchstart.passive="handleTouchStart"
          @touchmove.passive="handleTouchMove"
        />

        <div
          v-if="!loading && !loadError && !messages.length"
          class="pointer-events-none absolute inset-x-0 top-1/3 px-6 text-center text-lx-fs-sm text-lx-faint"
        >
          <template v-if="!current">
            <p>{{ t('chat.sideChat.noSession') }}</p>
            <button
              type="button"
              data-testid="side-chat-create"
              class="pointer-events-auto mt-2 cursor-pointer rounded-md border px-2.5 py-1 text-lx-fs-sm transition"
              :class="isDark ? 'border-lx-border-subtle text-lx-secondary hover:bg-lx-surface-hover' : 'border-lx-border text-lx-primary-soft hover:bg-lx-surface-sunken'"
              :disabled="creating"
              @click="startNewSession()"
            >{{ t('chat.sideChat.newSession') }}</button>
          </template>
          <template v-else>
            <p>{{ t('chat.sideChat.empty') }}</p>
            <p class="mt-1 opacity-80">{{ t('chat.sideChat.contextNote') }}</p>
          </template>
        </div>

        <transition
          enter-active-class="transition-all duration-200 ease-out"
          enter-from-class="opacity-0 translate-y-3"
          enter-to-class="opacity-100 translate-y-0"
          leave-active-class="transition-all duration-150 ease-in"
          leave-from-class="opacity-100 translate-y-0"
          leave-to-class="opacity-0 translate-y-3"
        >
          <div v-if="!isNearBottom && messages.length" class="absolute bottom-2 right-3 z-20">
            <button
              type="button"
              class="flex cursor-pointer items-center gap-1 rounded-full border px-2 py-1 text-lx-fs-sm shadow-lx-1 transition hover:scale-105"
              :class="isDark ? 'border-lx-border-subtle bg-lx-surface/90 text-lx-secondary' : 'border-lx-accent-soft/80 bg-lx-surface-hover text-lx-accent'"
              @click="handleScrollToBottomClick"
            >{{ t('chat.message.backToBottom') }}</button>
          </div>
        </transition>
      </div>

      <!-- 发送失败提示：受理被拒时的唯一可见出口（侧栏没有队列面板兜底） -->
      <div
        v-if="sendFailureNotice"
        :class="['shrink-0 flex items-start gap-2 px-3 py-1.5 text-lx-fs-sm', isDark ? 'bg-lx-danger/30 text-lx-danger' : 'bg-lx-danger-soft text-lx-danger']"
        role="alert"
      >
        <span class="flex-1">{{ sendFailureNotice.message }}</span>
        <button type="button" class="shrink-0 cursor-pointer underline" @click="dismissSendFailure()">{{ t('common.close') }}</button>
      </div>

      <!-- 输入区：独立实例（草稿与附件绑本侧栏会话 id，不能与主输入区共用） -->
      <div class="shrink-0 px-3 pb-3 pt-1">
        <ChatInputArea
          ref="inputAreaRef"
          :isSending="isSending"
          :uploadDraftImage="uploadImage"
          :deleteDraftImage="deleteImage"
          :uploadAttachment="uploadAttachment"
          :isDark="isDark"
          :contextUsage="contextUsage"
          :models="models"
          :selectedModelId="userConfig.modelId ?? undefined"
          :accessMode="userConfig.permissionMode"
          :envType="userConfig.envType"
          :reasoningEffort="reasoningEffort"
          :reasoningEffortPending="reasoningEffortPending"
          :reasoningEffortError="reasoningEffortError"
          :hasActiveSession="!!current?.id"
          :sessionId="current?.id"
          :canChangeWorkspace="false"
          @sendMessage="handleInputSend"
          @stopGeneration="handleStopGeneration"
          @updateModel="handleUpdateModel"
          @updateReasoningEffort="handleUpdateReasoningEffort"
          @inputBlur="saveDraftNow"
        />
      </div>
    </aside>
  </div>
</template>
