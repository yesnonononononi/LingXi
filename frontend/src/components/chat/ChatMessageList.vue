
<template>
  <!-- 滚动条占位恒定：ScrollCursorLoader 常驻 overflow-y-auto 与 scrollbar-gutter: stable，
       避免切换会话或消息从 0 长到满屏时滚动条一亮一灭导致内层列宽跳 10px。 -->
  <ScrollCursorLoader
    ref="scrollLoaderRef"
    v-bind="$attrs"
    class="scrollbar-thin relative flex flex-col flex-1 h-full border-t border-lx-border-subtle/70"
    direction="top"
    :threshold="80"
    :hasMore="!isLoading && !!hasMore"
    :loading="isLoadingMore"
    loadingText=""
    :preserve-scroll="!windowReady"
    :native-anchor="!windowReady"
    @load="emit('load')"
    @scroll="handleScroll"
  >
    <div :class="['w-full', { 'lx-chat-canvas': !compact }]">
    <!-- 内边距与失败横幅留在窗口坐标系之外：listRef 的顶边就是量高原点，不扣掉就整体错位 -->
    <div :class="['w-full', compact ? 'px-3.5 pt-4' : 'max-w-lx-chat mx-auto pt-6 px-4']">
      <!-- 历史消息加载失败：可见失败态 + 重试 -->
      <div
        v-if="historyLoadError"
        :class="['flex items-center justify-between gap-2 px-3 py-2 mb-3 rounded-xl border text-xs', isDark ? 'bg-lx-danger/40 border-lx-danger/60 text-lx-danger' : 'bg-lx-danger-soft border-lx-danger-soft text-lx-danger']"
      >
        <span>{{ historyLoadError }}</span>
        <button
          type="button"
          @click="emit('retryHistoryLoad')"
          :class="['px-2.5 py-1 rounded-lg border text-xs font-medium transition cursor-pointer shrink-0', isDark ? 'border-lx-danger text-lx-danger hover:bg-lx-danger/30' : 'border-lx-danger-soft text-lx-danger hover:bg-lx-danger-soft']"
        >
                    {{ t('common.retry') }}
        </button>
      </div>

      <div ref="listRef" class="w-full">

      <!-- 首次会话消息加载中 -->
      <LxSkeleton
        v-if="isLoading"
        variant="chat"
        :rows="compact ? 2 : 3"
        :compact="compact"
        :label="loadingText || t('chat.message.loadingConversation')"
        class="py-4"
      />

      <!-- 首次加载错误 -->
      <div v-else-if="loadError" class="py-8 text-center text-xs text-lx-muted space-y-2">
        <div class="text-lx-danger">{{ loadError }}</div>
        <button
          type="button"
          @click="emit('retryInitialLoad')"
          :class="['px-2.5 py-1 rounded-lg border text-xs cursor-pointer', isDark ? 'border-lx-border-strong hover:bg-lx-surface-elevated text-lx-tertiary' : 'border-lx-border-strong hover:bg-lx-surface-sunken text-lx-tertiary']"
        >
                    {{ t('common.retry') }}
        </button>
      </div>

      <!-- 空消息提示 -->
      <div v-else-if="!messages || messages.length === 0" class="py-12 text-center text-xs text-lx-muted select-none">
        {{ t('chat.message.noMessages') }}
      </div>

      <!-- 消息列表渲染（虚拟滚动）：只渲染视口附近的行，两端占位撑住滚动高度 -->
      <template v-else>
        <div
          v-if="topSpacerHeight > 0"
          class="pointer-events-none"
          :style="{height: topSpacerHeight + 'px'}"
          aria-hidden="true"
        ></div>
        <template v-for="entry in visibleMessages" :key="entry.key">
          <div class="min-w-0" :style="{paddingBottom: entry.index < messages.length - 1 ? rowGapPx : undefined}">
          <div :data-message-slot="entry.key" :data-message-id="entry.key" class="min-w-0">
          <SlotOutlet
            name="conversation.message.item"
            kind="single"
            :owner="{
              message: entry.message,
              taskRecipientName,
              subSessions,
              sessionId,
              isDark: !!isDark,
              turn: turnMap?.get(entry.message)?.turn ?? null,
              isGroupTail: turnMap ? (turnMap.get(entry.message)?.isGroupTail ?? false) : undefined,
              isLastAssistant: entry.index === computedLastAssistantIndex,
              isSending: !!isSending,
              canResend: Boolean(allowResend && !isSending),
              resendDisabledReason,
              branchDisabledReason: resolveBranchDisabledReason(turnMap?.get(entry.message)?.turn ?? null),
              dockPendingInteractionCards: !!dockPendingInteractionCards,
              onSelectSubSession: (id: string | number) => emit('selectSubSession', id),
              onResendUnsent: (id: string) => emit('resendUnsent', id),
              onEditResend: (message: ChatMessage) => emit('editResend', message),
              onBranch: (turnId: string) => emit('branch', turnId),
            }"
          >
            <component
              :is="injectedMessageItem"
              v-if="injectedMessageItem"
              :message="entry.message"
              :taskRecipientName="taskRecipientName"
              :subSessions="subSessions"
              :sessionId="sessionId"
              :isDark="isDark"
              :turn="turnMap?.get(entry.message)?.turn ?? null"
              :isGroupTail="turnMap ? (turnMap.get(entry.message)?.isGroupTail ?? false) : undefined"
              :isLastAssistant="entry.index === computedLastAssistantIndex"
              :isSending="isSending"
              :canResend="allowResend && !isSending"
              :resendDisabledReason="resendDisabledReason"
              :branchDisabledReason="resolveBranchDisabledReason(turnMap?.get(entry.message)?.turn ?? null)"
              :dockPendingInteractionCards="dockPendingInteractionCards"
              :onSelectSubSession="(id: string | number) => emit('selectSubSession', id)"
              :onResendUnsent="(id: string) => emit('resendUnsent', id)"
              :onEditResend="(message: ChatMessage) => emit('editResend', message)"
              :onBranch="(turnId: string) => emit('branch', turnId)"
            />
            <ChatMessageItem
              v-else
              :message="entry.message"
              :taskRecipientName="taskRecipientName"
              :subSessions="subSessions"
              :sessionId="sessionId"
              :isDark="isDark"
              :turn="turnMap?.get(entry.message)?.turn ?? null"
              :isGroupTail="turnMap ? (turnMap.get(entry.message)?.isGroupTail ?? false) : undefined"
              :isLastAssistant="entry.index === computedLastAssistantIndex"
              :isSending="isSending"
              :canResend="allowResend && !isSending"
              :resendDisabledReason="resendDisabledReason"
              :branchDisabledReason="resolveBranchDisabledReason(turnMap?.get(entry.message)?.turn ?? null)"
              :dockPendingInteractionCards="dockPendingInteractionCards"
              @selectSubSession="(id) => emit('selectSubSession', id)"
              @resendUnsent="(id) => emit('resendUnsent', id)"
              @editResend="message => emit('editResend', message)"
              @branch="(turnId) => emit('branch', turnId)"
            />
          </SlotOutlet>
          </div>
          </div>
        </template>
        <div
          v-if="bottomSpacerHeight > 0"
          class="pointer-events-none"
          :style="{height: bottomSpacerHeight + 'px'}"
          aria-hidden="true"
        ></div>
      </template>
      </div>
    </div>
    </div>
  </ScrollCursorLoader>
</template>


<script setup lang="ts">
import {computed, inject, ref} from 'vue';
import SlotOutlet from '../../extensions/slots/SlotOutlet.vue';
import {t} from '../../i18n';
import type {ChatMessage, ChatTurn, SubSessionVO} from '../../types/chat';
import {CHAT_MESSAGE_SLOTS_KEY} from '../../types/chatMessageSlots';
import ScrollCursorLoader from '../common/ScrollCursorLoader.vue';
import LxSkeleton from '../common/LxSkeleton.vue';
import ChatMessageItem from './ChatMessageItem.vue';
import {useMessageVirtualScroll} from '../../views/chat/useMessageVirtualScroll';
import {MESSAGE_ROW_GAP_PX} from '../../views/chat/messageWindow';

const slotOverrides = inject(CHAT_MESSAGE_SLOTS_KEY, undefined);
const injectedMessageItem = computed(() => slotOverrides?.messageItem);

const props = defineProps<{
  messages: ChatMessage[];
  taskRecipientName?: string;
  turnMap?: Map<ChatMessage, { turn: ChatTurn | null; isGroupTail: boolean }>;
  sessionId?: string | number;
  subSessions?: SubSessionVO[];
  isDark?: boolean;
  isSending?: boolean;
  allowResend?: boolean;
  /** 禁用编辑重发时的自定义提示（如外部 ACP 会话不支持编辑重发）。 */
  resendDisabledReason?: string;
  /** 当前会话是否为外部 ACP 会话（仅允许从最新一轮原生分叉）。 */
  isExternalAgent?: boolean;
  /** 外部 ACP 智能体是否声明支持原生 session/fork（false 时禁用分叉）。 */
  externalForkSupported?: boolean | null;
  isLoading?: boolean;
  loadingText?: string;
  loadError?: string | null;
  historyLoadError?: string | null;
  hasMore?: boolean;
  isLoadingMore?: boolean;
  lastAssistantIndex?: number;
  compact?: boolean;
  dockPendingInteractionCards?: boolean;
  /** 宿主自动吸底跟随意图（如 useChatScroll.shouldAutoScroll）；未传时由窗口状态机按距底阈值兜底。 */
  followBottom?: boolean;
}>();

const emit = defineEmits<{
  (e: 'load'): void;
  (e: 'retryHistoryLoad'): void;
  (e: 'retryInitialLoad'): void;
  (e: 'scroll', event: Event): void;
  (e: 'selectSubSession', id: string | number): void;
  /** 透传「未发送」气泡的重发请求（宿主负责清理本地气泡并重走发送链路）。 */
  (e: 'resendUnsent', messageId: string): void;
  (e: 'editResend', message: ChatMessage): void;
  (e: 'branch', turnId: string): void;
}>();

const scrollLoaderRef = ref<InstanceType<typeof ScrollCursorLoader> | null>(null);

const computedLastAssistantIndex = computed(() => {
  if (props.lastAssistantIndex !== undefined) return props.lastAssistantIndex;
  const msgs = props.messages;
  if (!msgs || msgs.length === 0) return -1;
  for (let i = msgs.length - 1; i >= 0; i--) {
    if (msgs[i].role === 'assistant') return i;
  }
  return -1;
});

const latestTurnId = computed<string | null>(() => {
  const map = props.turnMap;
  if (!map) return null;
  let latest: bigint | null = null;
  let latestRaw: string | null = null;
  for (const entry of map.values()) {
    const raw = entry.turn?.turnId;
    if (raw == null || raw === '') continue;
    try {
      const val = BigInt(raw);
      if (latest === null || val > latest) {
        latest = val;
        latestRaw = String(raw);
      }
    } catch {
      latestRaw = String(raw);
    }
  }
  return latestRaw;
});

const resolveBranchDisabledReason = (turn: ChatTurn | null): string | undefined => {
  if (!props.isExternalAgent) return undefined;
  if (props.externalForkSupported === false) return t('chat.branch.externalUnsupported');
  if (turn?.turnId && latestTurnId.value && String(turn.turnId) !== latestTurnId.value) {
    return t('chat.branch.externalLatestOnly');
  }
  return undefined;
};

const listRef = ref<HTMLElement | null>(null);

/** 行槽底部间距：写在槽自己身上，模型就不用再猜它算不算在行高里。 */
const rowGapPx = `${MESSAGE_ROW_GAP_PX}px`;

/** 窗口化渲染：量不到布局时退回整列渲染，绝不出空白面板。 */
const {
  ready: windowReady,
  plan: windowPlan,
  slotKeys,
  handleScroll: handleWindowScroll,
  scrollToBottom: scrollWindowToBottom,
  scrollToMessage: scrollWindowToMessage,
} = useMessageVirtualScroll({
  messages: () => props.messages ?? [],
  sessionId: () => props.sessionId,
  container: () => scrollLoaderRef.value?.getContainer?.() ?? null,
  list: () => listRef.value,
  suspended: () => Boolean(props.isLoading || props.loadError),
  followBottom: () => props.followBottom,
});

const visibleMessages = computed(() => {
  const messages = props.messages ?? [];
  const keys = slotKeys.value;
  if (!windowReady.value) {
    return messages.map((message, index) => ({message, index, key: keys[index]}));
  }
  const start = Math.min(Math.max(windowPlan.value.start, 0), messages.length);
  const end = Math.min(Math.max(windowPlan.value.end, start), messages.length);
  return messages.slice(start, end).map((message, offset) => ({
    message,
    index: start + offset,
    key: keys[start + offset],
  }));
});

const topSpacerHeight = computed(() => (windowReady.value ? windowPlan.value.topSpacer : 0));
const bottomSpacerHeight = computed(() => (windowReady.value ? windowPlan.value.bottomSpacer : 0));

const handleScroll = (e: Event) => {
  if (handleWindowScroll()) return;
  emit('scroll', e);
};

/**
 * 顶页翻页的位置补偿归谁做。
 *
 * <p>进入窗口化后位置由 {@code useMessageVirtualScroll} 统一负责（它能把前置段算进模型），
 * 滚动加载器再补一次就是二次补偿。滚动器自己排的那份补偿（triggerLoad 时预置的）同样要关掉，
 * 因此 {@code preserve-scroll} 也一并按 ready 关闭。</p>
 */
let loaderPrependArmed = false;

const beforePrepend = () => {
  loaderPrependArmed = !windowReady.value;
  if (loaderPrependArmed) scrollLoaderRef.value?.beforePrepend();
};

const afterPrepend = () => {
  if (!loaderPrependArmed) return;
  loaderPrependArmed = false;
  scrollLoaderRef.value?.afterPrepend();
};

defineExpose({
  scrollToBottom: (behavior?: ScrollBehavior) => {
    if (windowReady.value && (!behavior || behavior === 'auto')) {
      scrollWindowToBottom();
      return;
    }
    scrollLoaderRef.value?.scrollToBottom(behavior);
  },
  scrollToTop: (behavior?: ScrollBehavior) => scrollLoaderRef.value?.scrollToTop(behavior),
  scrollToMessage: (messageId: string): boolean => scrollWindowToMessage(messageId),
  beforePrepend,
  afterPrepend,
  restoreScrollPosition: () => {
    if (!windowReady.value) scrollLoaderRef.value?.restoreScrollPosition();
  },
  getContainer: () => scrollLoaderRef.value?.getContainer(),
  containerRef: computed(() => scrollLoaderRef.value?.containerRef),
  scrollLoaderRef
});
</script>
