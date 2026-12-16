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

/** 运行器注入的提示词段落前缀：上游摘要、运行上下文、失败重试提示。 */
const INJECTED_PREFIXES = ['【运行上下文】', '【上游节点产出】', '[RETRY FROM FAILURE]'];

interface PromptSegment {
  kind: 'task' | 'injected';
  text: string;
}

interface PromptBlock {
  id: string;
  peek: string;
  segments: PromptSegment[];
}

const firstLine = (content: string): string =>
  content.split('\n').map(line => line.trim()).find(line => line !== '') ?? '';

/** 按空行切段，把运行器注入的段落与节点任务剥开：注入段落是提示词脚手架，不是主线。 */
const inputSegments = (content: string): PromptSegment[] =>
  content
    .split(/\n{2,}/)
    .map(text => text.trim())
    .filter(text => text !== '')
    .map(text => ({
      kind: INJECTED_PREFIXES.some(prefix => text.startsWith(prefix)) ? 'injected' : 'task',
      text,
    }));

/** 节点输入：工作流节点子会话的 user 消息是运行器拼的提示词，不是人写的对话气泡。 */
const promptBlocks = computed<PromptBlock[]>(() =>
  props.messages
    .filter(message => message.role === 'user')
    .map(message => ({
      id: String(message.id),
      peek: firstLine(message.content ?? ''),
      segments: inputSegments(message.content ?? ''),
    })),
);

/** 模型答复与过程才是执行过程的主体，交给公共消息列表。 */
const answerMessages = computed<ChatMessage[]>(() =>
  props.messages.filter(message => message.role !== 'user'),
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

      <div v-if="promptBlocks.length" class="wf-transcript-input">
        <details v-for="block in promptBlocks" :key="block.id" class="wf-input-card">
          <summary class="wf-input-summary">
            <span class="wf-input-label">{{ t('filePreview.workflowNodeInput') }}</span>
            <span class="wf-input-peek">{{ block.peek }}</span>
          </summary>
          <div class="wf-input-body">
            <p
              v-for="(segment, segmentIndex) in block.segments"
              :key="block.id + '-' + segmentIndex"
              class="wf-input-segment"
              :class="'is-' + segment.kind"
            >{{ segment.text }}</p>
          </div>
        </details>
      </div>

      <ChatMessageList
        ref="listRef"
        data-testid="workflow-node-messages"
        :messages="answerMessages"
        :turnMap="turnMap"
        :taskRecipientName="subSession?.name"
        :sessionId="subSession?.id || subSessionId"
        :isDark="isDark"
        :isLoading="isLoading && answerMessages.length === 0"
        :loadingText="t('chat.subAgent.loadingTrajectory')"
        :loadError="answerMessages.length === 0 ? loadError : undefined"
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

.wf-transcript-input {
  display: flex;
  flex: none;
  flex-direction: column;
  gap: 4px;
  padding: 8px 12px 0;
}

.wf-input-card {
  border: 1px solid var(--file-line, var(--lx-border-subtle));
  border-radius: 8px;
  background: var(--file-tab, var(--lx-surface-sunken));
}

.wf-input-summary {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
  padding: 5px 8px;
  color: var(--file-muted, var(--lx-text-muted));
  font-size: var(--lx-font-size-sm, 11px);
  font-weight: 600;
  cursor: pointer;
}

.wf-input-label {
  flex: none;
}

.wf-input-peek {
  flex: 1 1 auto;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-weight: 400;
}

.wf-input-body {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 2px 8px 8px;
}

.wf-input-segment {
  margin: 0;
  overflow-wrap: anywhere;
  white-space: pre-wrap;
}

.wf-input-segment.is-task {
  color: var(--file-ink, var(--lx-text-primary));
  font-size: var(--lx-font-size-md, 12px);
  line-height: 1.55;
}

.wf-input-segment.is-injected {
  padding-top: 6px;
  border-top: 1px dashed var(--file-line, var(--lx-border-subtle));
  color: var(--file-muted, var(--lx-text-muted));
  font-size: var(--lx-font-size-sm, 11px);
  line-height: 1.5;
}
</style>
