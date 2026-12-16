<script setup lang="ts">
/**
 * 工作流节点实时/历史执行过程视图：在画布检查器内直接挂载公共 {@link ChatMessageList}，
 * 复刻主会话与子代理一致的思考步骤、工具调用折叠与流式跟随行为。
 */
import {computed, ref, watch} from 'vue';
import type {ChatMessage, ChatTurn, SubSessionVO} from '../../../types/chat';
import type {WorkflowNodeRunStatus} from '../../../types/workflow';
import type {StreamHealthState} from '../../../views/chat/sessionEventStream';
import {useChatScroll} from '../../../views/chat/useChatScroll';
import {t} from '../../../i18n';
import ChatMessageList from '../ChatMessageList.vue';
import SessionConnectionNotice from '../SessionConnectionNotice.vue';

const props = withDefaults(defineProps<{
  subSessionId: string | null;
  subSession?: SubSessionVO | null;
  messages: ChatMessage[];
  turnMap?: Map<ChatMessage, { turn: ChatTurn | null; isGroupTail: boolean }>;
  nodeStatus?: WorkflowNodeRunStatus;
  isDark?: boolean;
  isLoading?: boolean;
  loadError?: string;
  hasMore?: boolean;
  isLoadingMore?: boolean;
  loadMoreError?: string;
  streamHealthState?: StreamHealthState;
}>(), {
  subSession: null,
  turnMap: undefined,
  nodeStatus: undefined,
  isDark: false,
  isLoading: false,
  loadError: '',
  hasMore: false,
  isLoadingMore: false,
  loadMoreError: '',
  streamHealthState: undefined,
});

const emit = defineEmits<{
  (e: 'loadMore'): void;
  (e: 'retry'): void;
  (e: 'reconnect'): void;
}>();

const listRef = ref<InstanceType<typeof ChatMessageList> | null>(null);

const {
  scrollToBottomForce,
  scrollToBottomIfAuto,
  handleMessagesScroll,
  handleMessagesWheel,
  handleTouchStart,
  handleTouchMove,
} = useChatScroll({ messagesContainerRef: listRef });

watch(
  [() => props.subSessionId, () => props.isLoading, listRef],
  ([subId, loading]) => {
    if (subId && !loading) scrollToBottomForce();
  },
  { flush: 'post', immediate: true },
);

const lastMessageActivity = computed(() => {
  const msgs = props.messages || [];
  const last = msgs[msgs.length - 1];
  if (!last) return '';
  const steps = last.thoughtSteps || [];
  const lastStepLen = steps.length > 0 ? (steps[steps.length - 1].content?.length ?? 0) : 0;
  return [
    msgs.length,
    last.id,
    last.content?.length ?? 0,
    steps.length,
    lastStepLen,
    last.toolCalls?.length ?? 0,
    last.aiMessages?.length ?? 0,
    last.isComplete ? 1 : 0,
  ].join('|');
});

watch(lastMessageActivity, () => {
  if (!props.isLoading && !props.isLoadingMore) scrollToBottomIfAuto();
});

const isLiveNode = computed(
  () => props.nodeStatus === 'RUNNING' || props.nodeStatus === 'SUSPENDED',
);
</script>

<template>
  <div class="wf-transcript">
    <SessionConnectionNotice
      v-if="streamHealthState && isLiveNode"
      :state="streamHealthState"
      @reconnect="emit('reconnect')"
    />

    <p v-if="!subSessionId" class="wf-transcript-empty">
      {{
        nodeStatus === 'PREPARED'
          ? t('filePreview.workflowTranscriptWaiting')
          : t('filePreview.workflowTranscriptUnavailable')
      }}
    </p>

    <div v-else class="wf-transcript-scroll">
      <div v-if="messages.length > 0 && (isLoading || loadError)" class="wf-transcript-banner" role="status">
        <span>{{ loadError || t('chat.subAgent.loadingTrajectory') }}</span>
        <button v-if="loadError" type="button" class="wf-transcript-retry" @click="emit('retry')">
          {{ t('common.retry') }}
        </button>
      </div>

      <ChatMessageList
        ref="listRef"
        data-testid="workflow-node-messages"
        :messages="messages"
        :turnMap="turnMap"
        :taskRecipientName="subSession?.name"
        :sessionId="subSession?.id || subSessionId"
        :isDark="isDark"
        :isLoading="isLoading && messages.length === 0"
        :loadingText="t('chat.subAgent.loadingTrajectory')"
        :loadError="messages.length === 0 ? loadError : undefined"
        :hasMore="hasMore"
        :isLoadingMore="isLoadingMore"
        :historyLoadError="loadMoreError"
        :compact="true"
        @load="emit('loadMore')"
        @retryInitialLoad="emit('retry')"
        @retryHistoryLoad="emit('retry')"
        @scroll="handleMessagesScroll"
        @wheel.passive="handleMessagesWheel"
        @touchstart.passive="handleTouchStart"
        @touchmove.passive="handleTouchMove"
      />
    </div>
  </div>
</template>

<style scoped>
.wf-transcript {
  display: flex;
  flex: 1 1 0%;
  flex-direction: column;
  min-width: 0;
  min-height: 0;
  background: var(--file-bg, var(--lx-surface));
}

.wf-transcript-scroll {
  position: relative;
  display: flex;
  flex: 1 1 0%;
  flex-direction: column;
  min-width: 0;
  min-height: 0;
  overflow: hidden;
}

.wf-transcript-empty {
  margin: 0;
  padding: 24px 16px;
  font-size: var(--lx-font-size-md, 12px);
  line-height: 1.6;
  color: var(--file-muted, var(--lx-text-muted));
  text-wrap: pretty;
}

.wf-transcript-banner {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 8px 16px;
  border-bottom: 1px solid var(--file-line, var(--lx-border-subtle));
  font-size: var(--lx-font-size-sm, 11px);
  color: var(--file-muted, var(--lx-text-muted));
}

.wf-transcript-retry {
  padding: 2px 8px;
  border: 1px solid var(--file-line, var(--lx-border-subtle));
  border-radius: 6px;
  background: transparent;
  color: var(--file-ink, var(--lx-text-primary));
  font-size: var(--lx-font-size-sm, 11px);
  cursor: pointer;
}

.wf-transcript-retry:hover {
  background: var(--file-tab, var(--lx-surface-sunken));
}
</style>
