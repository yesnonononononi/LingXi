
<template>
  <!-- 滚动条占位恒定：ScrollCursorLoader 常驻 overflow-y-auto 与 scrollbar-gutter: stable，
       避免切换会话或消息从 0 长到满屏时滚动条一亮一灭导致内层列宽跳 10px。 -->
  <ScrollCursorLoader
    ref="scrollLoaderRef"
    v-bind="$attrs"
    class="scrollbar-thin relative flex flex-col flex-1 h-full"
    direction="top"
    :threshold="80"
    :hasMore="!isLoading && !!hasMore"
    :loading="isLoadingMore"
    loadingText=""
    @load="emit('load')"
    @scroll="handleScroll"
  >
    <div :class="['flex-1 w-full space-y-3', compact ? 'px-3.5 py-4' : 'max-w-lx-chat mx-auto pt-6 pb-3 px-4']">
      <!-- 历史消息加载失败：可见失败态 + 重试 -->
      <div
        v-if="historyLoadError"
        :class="['flex items-center justify-between gap-2 px-3 py-2 rounded-xl border text-xs', isDark ? 'bg-lx-danger/40 border-lx-danger/60 text-lx-danger' : 'bg-lx-danger-soft border-lx-danger-soft text-lx-danger']"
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

      <!-- 首次会话消息加载中 -->
      <div v-if="isLoading" class="flex flex-col items-center justify-center py-20 text-xs text-lx-muted gap-3 select-none">
        <svg class="animate-spin h-6 w-6 text-lx-accent" viewBox="0 0 24 24" fill="none">
          <circle class="opacity-25" cx="12" cy="12" r="10" stroke="currentColor" stroke-width="4"></circle>
          <path class="opacity-75" fill="currentColor" d="M4 12a8 8 0 018-8v8H4z"></path>
        </svg>
        <span class="tracking-wide">{{ loadingText || t('chat.message.loadingConversation') }}</span>
      </div>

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

      <!-- 消息列表渲染 -->
      <template v-else>
        <template v-for="(msg, idx) in messages" :key="msg.id">
          <SlotOutlet
            name="conversation.message.item"
            kind="single"
            :owner="{
              message: msg,
              taskRecipientName,
              subSessions,
              sessionId,
              isDark: !!isDark,
              turn: turnMap?.get(msg)?.turn ?? null,
              isGroupTail: turnMap ? (turnMap.get(msg)?.isGroupTail ?? false) : undefined,
              isLastAssistant: idx === computedLastAssistantIndex,
              isSending: !!isSending,
              canResend: Boolean(allowResend && !isSending),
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
              :message="msg"
              :taskRecipientName="taskRecipientName"
              :subSessions="subSessions"
              :sessionId="sessionId"
              :isDark="isDark"
              :turn="turnMap?.get(msg)?.turn ?? null"
              :isGroupTail="turnMap ? (turnMap.get(msg)?.isGroupTail ?? false) : undefined"
              :isLastAssistant="idx === computedLastAssistantIndex"
              :isSending="isSending"
              :canResend="allowResend && !isSending"
              :dockPendingInteractionCards="dockPendingInteractionCards"
              :onSelectSubSession="(id: string | number) => emit('selectSubSession', id)"
              :onResendUnsent="(id: string) => emit('resendUnsent', id)"
              :onEditResend="(message: ChatMessage) => emit('editResend', message)"
              :onBranch="(turnId: string) => emit('branch', turnId)"
            />
            <ChatMessageItem
              v-else
              :message="msg"
              :taskRecipientName="taskRecipientName"
              :subSessions="subSessions"
              :sessionId="sessionId"
              :isDark="isDark"
              :turn="turnMap?.get(msg)?.turn ?? null"
              :isGroupTail="turnMap ? (turnMap.get(msg)?.isGroupTail ?? false) : undefined"
              :isLastAssistant="idx === computedLastAssistantIndex"
              :isSending="isSending"
              :canResend="allowResend && !isSending"
              :dockPendingInteractionCards="dockPendingInteractionCards"
              @selectSubSession="(id) => emit('selectSubSession', id)"
              @resendUnsent="(id) => emit('resendUnsent', id)"
              @editResend="message => emit('editResend', message)"
              @branch="(turnId) => emit('branch', turnId)"
            />
          </SlotOutlet>
        </template>
      </template>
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
import ChatMessageItem from './ChatMessageItem.vue';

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
  isLoading?: boolean;
  loadingText?: string;
  loadError?: string | null;
  historyLoadError?: string | null;
  hasMore?: boolean;
  isLoadingMore?: boolean;
  lastAssistantIndex?: number;
  compact?: boolean;
  dockPendingInteractionCards?: boolean;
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

const handleScroll = (e: Event) => {
  emit('scroll', e);
};

defineExpose({
  scrollToBottom: (behavior?: ScrollBehavior) => scrollLoaderRef.value?.scrollToBottom(behavior),
  scrollToTop: (behavior?: ScrollBehavior) => scrollLoaderRef.value?.scrollToTop(behavior),
  beforePrepend: () => scrollLoaderRef.value?.beforePrepend(),
  afterPrepend: () => scrollLoaderRef.value?.afterPrepend(),
  restoreScrollPosition: () => scrollLoaderRef.value?.restoreScrollPosition(),
  getContainer: () => scrollLoaderRef.value?.getContainer(),
  containerRef: computed(() => scrollLoaderRef.value?.containerRef),
  scrollLoaderRef
});
</script>
