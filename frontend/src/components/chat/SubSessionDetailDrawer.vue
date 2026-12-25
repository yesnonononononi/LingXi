<script setup lang="ts">
import SessionConnectionNotice from './SessionConnectionNotice.vue';
import type {StreamHealthState} from '../../views/chat/sessionEventStream';
import {computed, ref, watch} from 'vue';
import type {ChatMessage, SubSessionVO, ToolCallTrace} from '../../types/chat';
import {chatApi} from '../../services/chat';
import {formatClockTime} from '../../utils/format';
import {absorbSubSessionHistory} from '../../views/chat/subSessionHistory';
import {parseToolDiff} from '../../utils/toolDiff';
import {AgentToolName} from '../../utils/toolNames';
import {unwrapToolResultEnvelope} from '../../utils/toolMeta';
import {formatExternalToolPayload, isToolInProgress} from '../../utils/toolRowUi';
import {resolveToolRenderName} from '../../utils/toolDisplayNames';
import McpServerHint from './process/McpServerHint.vue';
import ToolDiffLabel from './process/ToolDiffLabel.vue';
import ToolStatusTag from './process/ToolStatusTag.vue';
import {toSubItemStatus} from '../../utils/subSessionStatus';
import {subItemStatusLabel} from '../../utils/asyncDelegation';
import {useCopyFeedback} from '../../composables/useCopyFeedback';
import MarkdownRenderer from './MarkdownRenderer.vue';
import AgentAvatar from '../common/AgentAvatar.vue';
import ModelRetryNotice from './ModelRetryNotice.vue';
import SessionContextUsage from './SessionContextUsage.vue';
import TaskProgressDock from './TaskProgressDock.vue';
import type {SubSessionTaskProgressState} from '../../views/chat/useSubSessionTaskProgress';
import {useTheme} from '../../composables/useTheme';
import LxSkeleton from '../common/LxSkeleton.vue';
import {useChatScroll} from '../../views/chat/useChatScroll';
import {useStreamStickyScroll} from '../../composables/useStreamStickyScroll';
import {useI18n} from '../../i18n';

const props = defineProps<{
  isOpen: boolean;
  subSession: SubSessionVO | null;
  /** 任务清单 / 后台任务数据源：由宿主按正在查看的子会话提供，与右侧面板共用同一份。 */
  taskProgress?: SubSessionTaskProgressState;
  isDark?: boolean;
  streamHealthState?: StreamHealthState;
}>();

const { t } = useI18n();

const { isDark: themeIsDark } = useTheme();
const isDark = computed(() => props.isDark ?? themeIsDark.value);

const emit = defineEmits<{
  (e: 'reconnect'): void;
  (e: 'close'): void;
}>();

const isLoading = ref(false);
const messagesContainerRef = ref<HTMLElement | null>(null);
const scroll = useChatScroll({
  messagesContainerRef: computed(() => ({ getContainer: () => messagesContainerRef.value })),
});

watch([() => props.isOpen, () => props.subSession?.id, isLoading, messagesContainerRef],
  ([open, id, loading]) => {
    if (open && id != null && !loading) scroll.scrollToBottomForce();
  }, { flush: 'post', immediate: true });
/**
 * 展示数据直接取自会话 VO 上的**实时数组**（与右侧面板、实时 reducer 同一份）。
 *
 * <p>抽屉不再持有私有副本：副本既收不到实时事件（模型重试这类瞬时态在抽屉里彻底不可见），
 * 也会和右侧面板出现两套内容。历史分页只往里补齐，见 {@link absorbSubSessionHistory}。</p>
 */
const messages = computed<ChatMessage[]>(() => props.subSession?.messages ?? []);
/** 加载失败标记：区分「加载失败（可重试）」与「确实为空」 */
const loadError = ref(false);
// 复制反馈（布尔键控；见 composables/useCopyFeedback.ts）
const { isCopied: copied, copy: copyRaw } = useCopyFeedback();
const expandedThoughtMsgIds = ref<Record<string, boolean>>({});
const toggleThought = (msgId: string) => {
  expandedThoughtMsgIds.value[msgId] = !expandedThoughtMsgIds.value[msgId];
};

const expandedToolCallIds = ref<Record<string, boolean>>({});
const toggleToolCall = (tcId: string) => {
  expandedToolCallIds.value[tcId] = !expandedToolCallIds.value[tcId];
};

const shouldShowToolQuery = (tc: ToolCallTrace): boolean => {
  if (!tc.query) return false;
  if (tc.isExternal) return true;
  return tc.toolName === AgentToolName.ExecuteCommand
    || tc.toolName === AgentToolName.EditFile
    || tc.toolName === AgentToolName.WriteFile;
};

/**
 * 该工具是否有可展开的内容。
 *
 * <p>详情里只有「原始参数（外部 ACP 工具或内置命令/编辑工具）」与「执行结果」两块，都没有就不该给一个
 * 展开后空白的箭头。读文件是典型：它的结果是文件正文，后端已不下发，展开只会是空的。</p>
 */
const hasToolDetail = (tc: ToolCallTrace): boolean => {
  return shouldShowToolQuery(tc) || !!tc.result || !!tc.liveOutput;
};

/** 正在流式输出的子会话命令工具列表，用于实时终端输出框贴底跟随。 */
const liveToolOutputs = computed(() =>
  messages.value.flatMap(msg =>
    (msg.toolCalls ?? []).filter(tc => !!tc.liveOutput && (isToolInProgress(tc.status) || !tc.result))
  )
);
const liveOutputScroll = useStreamStickyScroll({
  streamSignature: () => liveToolOutputs.value.map(tc => `${tc.id}:${tc.liveOutput?.length ?? 0}`).join('|'),
  boxIds: () => liveToolOutputs.value.map(tc => tc.id),
  shouldStickOnMount: () => true,
});

let messagesRequestVersion = 0;
const loadMessages = async () => {
  const version = ++messagesRequestVersion;
  const sub = props.subSession;
  if (!sub || !sub.id) {
    isLoading.value = false;
    loadError.value = false;
    return;
  }

  isLoading.value = true;
  loadError.value = false;
  try {
    // 与主会话/右侧面板共用同一条历史管线：分页拉取后并入会话 VO 的实时数组，
    // 抽屉因此与实时事件读同一份数据（失败轮合成气泡也在同一处完成）。
    const res = await chatApi.fetchSessionMessages(sub.id, null, 100);
    if (version !== messagesRequestVersion) return;
    if (res.ok) {
      absorbSubSessionHistory(props.subSession, res.data);
    } else {
      // 加载失败：区别于「确实为空」，置失败态允许重试
      loadError.value = true;
    }
  } catch (err) {
    if (version !== messagesRequestVersion) return;
    console.error('加载子会话消息列表失败:', err);
    loadError.value = true;
  } finally {
    if (version === messagesRequestVersion) isLoading.value = false;
  }
};

watch(
  () => [props.isOpen, props.subSession?.id],
  ([open]) => {
    if (open) {
      void loadMessages();
    } else {
      messagesRequestVersion += 1;
      isLoading.value = false;
    }
  },
  { immediate: true }
);


const displayAgentName = computed(() => {
  return props.subSession?.agentName || (props.subSession?.agentId ? t('chat.subSession.agentIdFallback', { id: props.subSession.agentId }) : t('chat.subSession.agentFallback'));
});

/**
 * 状态栏展示态：权威来源是 {@code subSession.runStatus} + {@code lastOutcome}，
 * 复用 {@link toSubItemStatus}（唯一定义处），不硬编码、不二次猜测。
 * 子代理可能还在跑（协作式委派下工具早已 COMPLETED），因此绝不能写死「执行完成」。
 */
const subStatus = computed(() => toSubItemStatus(props.subSession?.runStatus, props.subSession?.lastOutcome));
const subStatusText = computed(() => subItemStatusLabel(subStatus.value));

const copyAllContent = () => {
  const text = messages.value
    .map(m => `${m.role === 'user' ? t('chat.subSession.delegatedTaskPrefix') : t('chat.subSession.subAgentReplyPrefix')}:\n${m.content}`)
    .join('\n\n');
  void copyRaw(text);
};

/**
 * 工具 diff 统计：统一走 utils/toolDiff.ts 的 parseToolDiff（收敛原因见该模块头注释）。
 * 仅把「未知(null)」适配成模板约定的 undefined 形态；原 `catch {}` 静默吞异常已由该模块统一告警。
 * 注意：此处**不传 description** —— 原实现只读结构化字段与 result，
 * 传入 description 会额外启用 `+N -M` 正则回退（rawArgs 可能命中），非严格等价。
 */
const getToolDiffStat = (tc: ToolCallTrace): { plusLines?: number; minusLines?: number } | null => {
  const stat = parseToolDiff({
    toolName: tc.toolName,
    category: tc.category,
    plusLines: tc.plusLines,
    minusLines: tc.minusLines,
    result: tc.result,
    context: `toolCall ${tc.id}`
  });
  if (!stat) return null;
  return {
    plusLines: stat.plusLines ?? undefined,
    minusLines: stat.minusLines ?? undefined
  };
};
</script>

<template>
  <Teleport to="body">
    <!-- 遮罩背景 -->
    <Transition
      enter-active-class="transition duration-300 ease-out"
      enter-from-class="opacity-0"
      enter-to-class="opacity-100"
      leave-active-class="transition duration-200 ease-in"
      leave-from-class="opacity-100"
      leave-to-class="opacity-0"
    >
      <div
        v-if="isOpen"
        class="fixed inset-0 bg-lx-surface-hover backdrop-blur-xs z-50 transition-opacity"
        @click="emit('close')"
      />
    </Transition>

    <!-- 右侧滑出抽屉面板 -->
    <Transition
      enter-active-class="transition duration-300 ease-out transform"
      enter-from-class="translate-x-full"
      enter-to-class="translate-x-0"
      leave-active-class="transition duration-200 ease-in transform"
      leave-from-class="translate-x-0"
      leave-to-class="translate-x-full"
    >
      <aside
        v-if="isOpen"
        :class="[
          'fixed inset-y-0 right-0 w-full max-w-2xl shadow-2xl z-50 flex flex-col border-l transition-colors backdrop-blur-2xl',
          isDark ? 'bg-lx-surface-hover border-lx-border-subtle text-lx-primary-soft shadow-lx-3' : 'bg-lx-surface border-lx-border text-lx-primary-soft'
        ]"
      >
        <!-- 抽屉头部 -->
        <div :class="['px-6 py-4 border-b flex items-center justify-between shrink-0', isDark ? 'border-lx-border-subtle bg-lx-surface-hover' : 'border-lx-border-faint bg-lx-canvas-subtle/70']">
          <div class="flex items-center gap-3 min-w-0">
            <AgentAvatar :name="displayAgentName" :size="36" />
            <div class="min-w-0">
              <div class="flex items-center gap-2">
                <h3 class="min-w-0 font-semibold text-sm truncate dark:text-lx-primary">{{ displayAgentName }}</h3>
                <SessionContextUsage :session="subSession" :isDark="isDark" />
                <span :class="['text-lx-fs-sm px-2 py-0.5 rounded-full font-mono font-medium', isDark ? 'bg-lx-info/15 text-lx-info border border-lx-info/30' : 'bg-lx-accent-soft text-lx-accent border border-lx-accent-soft']">
                  {{ t('chat.subSession.sessionLabel', { id: subSession?.id ?? '' }) }}
                </span>
              </div>
              <p class="text-xs text-lx-muted dark:text-lx-primary truncate mt-0.5">
                {{ subSession?.name || subSession?.task || t('chat.subSession.fallbackName') }}
              </p>
            </div>
          </div>

          <div class="flex items-center gap-2 shrink-0">
            <!-- 复制按钮 -->
            <button
              v-if="messages.length > 0"
              @click="copyAllContent"
              :class="['px-2.5 py-1.5 rounded-lg text-xs font-medium border flex items-center gap-1.5 transition cursor-pointer', isDark ? 'border-lx-border-subtle hover:bg-lx-surface-hover text-lx-tertiary' : 'border-lx-border hover:bg-lx-surface-sunken text-lx-tertiary']"
              :title="copied ? t('chat.subSession.copyAllDone') : t('chat.subSession.copyAll')"
            >
              <svg class="w-3.5 h-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M8 16H6a2 2 0 01-2-2V6a2 2 0 012-2h8a2 2 0 012 2v2m-6 12h8a2 2 0 002-2v-8a2 2 0 00-2-2h-8a2 2 0 00-2 2v8a2 2 0 002 2z" />
              </svg>
              <span>{{ copied ? t('chat.subSession.copied') : t('chat.subSession.copyConversation') }}</span>
            </button>

            <!-- 关闭按钮 -->
            <button
              @click="emit('close')"
              :class="['p-1.5 rounded-lg text-lx-faint hover:text-lx-tertiary hover:bg-lx-surface-hover transition cursor-pointer']"
              :title="t('chat.subSession.closeDetail')"
            >
              <svg class="w-5 h-5" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M6 18L18 6M6 6l12 12" />
              </svg>
            </button>
          </div>
        </div>

        <!-- 会话状态与指标信息栏 -->
        <div :class="['px-6 py-2.5 border-b text-xs flex items-center justify-between gap-4 flex-wrap select-none', isDark ? 'border-lx-border-subtle bg-lx-surface-hover text-lx-faint' : 'border-lx-border-faint bg-lx-canvas-subtle/40 text-lx-muted']">
          <div class="flex items-center gap-4">
            <span class="flex items-center gap-1.5">
              <span :class="{ 'lx-sweep-text': subStatus === 'running' }">{{ subStatusText }}</span>
            </span>
          </div>
          <div v-if="subSession?.createTime" class="font-mono opacity-80 text-lx-fs-sm">
            {{ t('chat.subSession.createdAt', { time: new Date(subSession.createTime).toLocaleString() }) }}
          </div>
        </div>

        <SessionConnectionNotice :state="streamHealthState" @reconnect="emit('reconnect')" />

        <!-- 消息列表正文区域 -->
        <div ref="messagesContainerRef" data-testid="sub-session-detail-messages" class="flex-1 min-h-0 overflow-y-auto p-6 scrollbar-thin"
          @scroll="scroll.handleMessagesScroll" @wheel.passive="scroll.handleMessagesWheel"
          @touchstart.passive="scroll.handleTouchStart" @touchmove.passive="scroll.handleTouchMove">
          <div class="space-y-6">
          <div v-if="messages.length && (isLoading || loadError)" class="text-xs text-lx-muted" role="status">
            <span>{{ t(loadError ? 'chat.subSession.loadFailed' : 'chat.subSession.loadingTrajectory') }}</span>
            <button v-if="loadError" class="ml-2 underline" @click="loadMessages">{{ t('common.retry') }}</button>
          </div>
          <!-- 加载中骨架屏 -->
          <LxSkeleton
            v-if="isLoading && !messages.length"
            variant="chat"
            :rows="2"
            compact
            :label="t('chat.subSession.loadingTrajectory')"
            class="py-2"
          />

          <!-- 加载失败状态（区别于「确实为空」，可重试） -->
          <div v-else-if="loadError && !messages.length" class="py-16 text-center text-lx-muted text-xs flex flex-col items-center gap-3">
            <div class="w-12 h-12 rounded-full flex items-center justify-center bg-lx-danger/10 text-lx-danger">
              <svg class="w-6 h-6" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M12 9v2m0 4h.01m-6.938 4h13.856c1.54 0 2.502-1.667 1.732-3L13.732 4c-.77-1.333-2.694-1.333-3.464 0L3.34 16c-.77 1.333.192 3 1.732 3z" />
              </svg>
            </div>
                        <span>{{ t('chat.subSession.loadFailed') }}</span>
            <button
              type="button"
              @click="loadMessages"
              :class="['px-3 py-1.5 rounded-lg text-xs font-medium border transition cursor-pointer', isDark ? 'border-lx-panel-border hover:bg-lx-panel-hover text-lx-tertiary' : 'border-lx-border hover:bg-lx-surface-sunken text-lx-tertiary']"
            >
              {{ t('common.retry') }}
            </button>
          </div>

          <!-- 空列表状态 -->
          <div v-else-if="messages.length === 0" class="py-16 text-center text-lx-muted text-xs">
            <div class="w-12 h-12 mx-auto mb-3 rounded-full flex items-center justify-center bg-lx-surface-active/10 text-lx-muted">
              <svg class="w-6 h-6" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M8 12h.01M12 12h.01M16 12h.01M21 12c0 4.418-4.03 8-9 8a9.863 9.863 0 01-4.255-.949L3 20l1.395-3.72C3.512 15.042 3 13.574 3 12c0-4.418 4.03-8 9-8s9 3.582 9 8z" />
              </svg>
            </div>
            <span>{{ t('chat.subSession.empty') }}</span>
          </div>

          <!-- 消息时序气泡 -->
          <template v-else>
            <div
              v-for="msg in messages"
              :key="msg.id"
              class="flex flex-col gap-2"
            >
              <!-- 角色标识与时间 -->
              <div class="flex items-center gap-2 text-xs text-lx-muted select-none">
                <span :class="['font-medium px-2 py-0.5 rounded text-lx-fs-sm', msg.role === 'user' ? (isDark ? 'bg-lx-accent/30 text-lx-accent' : 'bg-lx-accent-soft text-lx-accent') : (isDark ? 'bg-lx-accent/30 text-lx-accent' : 'bg-lx-accent-soft text-lx-accent')]">
                  {{ msg.role === 'user' ? t('chat.subSession.managerInstruction') : displayAgentName }}
                </span>
                <span class="font-mono text-lx-fs-sm">{{ formatClockTime(msg.timestamp) }}</span>
              </div>

              <!-- 思考过程折叠 (CoT) -->
              <div v-if="msg.thoughtSteps?.length" class="space-y-1.5 my-1">
                <button
                  type="button"
                  @click="toggleThought(msg.id)"
                  class="text-xs font-medium flex items-center gap-1.5 cursor-pointer transition select-none"
                >
                  <svg :class="['w-3 h-3 text-lx-tertiary transition-transform duration-200', expandedThoughtMsgIds[msg.id] ? 'rotate-90' : '']" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                    <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M9 5l7 7-7 7" />
                  </svg>
                  <span
                    :class="{ 'lx-sweep-text': !msg.isComplete && !msg.isSuspended && msg.thoughtSteps.some(step => step.status === 'running') }"
                  >{{ t('chat.subSession.deepThinking') }}</span>
                </button>
                <div
                  v-if="expandedThoughtMsgIds[msg.id]"
                  :class="[
                    'my-2 ml-1 border-l-[3px] pl-4 pr-2 max-h-72 overflow-y-auto scrollbar-thin select-text space-y-3',
                    isDark ? 'border-lx-border-strong' : 'border-lx-border'
                  ]"
                >
                  <MarkdownRenderer
                    v-for="step in msg.thoughtSteps"
                    :key="step.id"
                    :content="step.content"
                    :is-dark="isDark"
                    :thinking-text="true"
                    :streaming="!!msg.isThinking && !msg.isComplete && !msg.isSuspended && step.status === 'running'"
                    :reveal-initial="!!msg.isThinking && !msg.isComplete && !msg.isSuspended && step.status === 'running'"
                  />
                </div>
              </div>

              <!-- 内部工具调用记录 (默认折叠) -->
              <div v-if="msg.toolCalls?.length" class="space-y-1.5 my-1">
                <div
                  v-for="tc in msg.toolCalls"
                  :key="tc.id"
                  :class="['rounded-xl border text-xs font-mono transition overflow-hidden', isDark ? 'border-lx-border-subtle bg-lx-surface-hover' : 'border-lx-border bg-lx-canvas-subtle']"
                >
                  <button
                    type="button"
                    :disabled="!hasToolDetail(tc)"
                    @click="toggleToolCall(tc.id)"
                    class="w-full p-2.5 flex items-center justify-between text-lx-muted transition select-none text-left"
                    :class="hasToolDetail(tc) ? 'hover:text-lx-secondary cursor-pointer' : 'cursor-default'"
                  >
                    <div class="flex items-center gap-2 truncate min-w-0">
                      <!-- 与主过程框同一规则：无详情时留出箭头位，避免指示灯列左移 -->
                      <svg
                        v-if="hasToolDetail(tc)"
                        :class="['w-3.5 h-3.5 text-lx-muted transition-transform duration-200 shrink-0', expandedToolCallIds[tc.id] ? 'rotate-90' : '']"
                        fill="none"
                        stroke="currentColor"
                        viewBox="0 0 24 24"
                      >
                        <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M9 5l7 7-7 7" />
                      </svg>
                      <span v-else class="w-3.5 h-3.5 shrink-0" aria-hidden="true"></span>
                      <ToolStatusTag :status="tc.status" class="text-xs" />
                      <span class="font-semibold text-lx-tertiary dark:text-lx-primary-soft truncate">{{ tc.isExternal ? tc.toolName : resolveToolRenderName(tc.toolName) }}</span>
                      <McpServerHint
                        v-if="!tc.isExternal"
                        :tool-name="tc.toolName"
                        class="text-lx-muted hover:text-lx-secondary transition-colors"
                      />
                      <!-- diff 口径与主过程行同源，见 ToolDiffLabel -->
                      <ToolDiffLabel v-if="!tc.isExternal" :stat="getToolDiffStat(tc)" size="sm" />
                    </div>
                    <span class="text-lx-fs-sm shrink-0">{{ tc.status || 'done' }}</span>
                  </button>

                  <div v-if="hasToolDetail(tc) && expandedToolCallIds[tc.id]" class="px-3 pb-3 pt-0 space-y-2 border-t border-lx-border-strong/30">
                    <pre v-if="shouldShowToolQuery(tc)" :class="['text-lx-fs-sm text-lx-tertiary overflow-auto scrollbar-thin max-h-32 mt-2 p-2 rounded-lg bg-lx-surface-hover border border-lx-border-subtle', tc.isExternal ? 'whitespace-pre-wrap break-all' : 'whitespace-pre']">{{ tc.isExternal ? formatExternalToolPayload(tc.query) : tc.query }}</pre>
                    <pre v-if="tc.liveOutput && (isToolInProgress(tc.status) || !tc.result)" :ref="(el) => liveOutputScroll.setBoxRef(tc.id, el)" class="text-lx-fs-sm text-lx-secondary overflow-auto whitespace-pre scrollbar-thin max-h-48 p-2 rounded-lg bg-lx-surface-hover border border-lx-border-subtle" @scroll="liveOutputScroll.handleScroll(tc.id, $event)">{{ tc.liveOutput }}</pre>
                    <pre v-else-if="tc.result" :class="['text-lx-fs-sm text-lx-secondary overflow-auto scrollbar-thin max-h-48 p-2 rounded-lg bg-lx-surface-hover border border-lx-border-subtle', tc.isExternal ? 'whitespace-pre-wrap break-all' : 'whitespace-pre']">{{ tc.isExternal ? formatExternalToolPayload(tc.result) : unwrapToolResultEnvelope(tc.result) }}</pre>
                  </div>
                </div>
              </div>

              <!-- 模型失败等待重试：与主消息列表共用同一份提示实现 -->
              <ModelRetryNotice v-if="msg.modelRetry" :retry="msg.modelRetry" />

              <!-- 消息正文 -->
              <div
                :class="[
                  'p-4 rounded-2xl text-sm leading-relaxed border transition-colors shadow-2xs',
                  msg.role === 'user'
                    ? (isDark ? 'bg-lx-info/20 border-lx-info/30 text-lx-info' : 'bg-lx-accent-soft border-lx-accent-soft text-lx-primary')
                    : (isDark ? 'bg-lx-surface-hover border-lx-border-subtle text-lx-primary-soft shadow-lx-2' : 'bg-lx-surface border-lx-border text-lx-primary')
                ]"
              >
                <MarkdownRenderer :content="msg.content" :is-dark="isDark"
                  :streaming="!!msg.isThinking && !msg.isComplete && !msg.isSuspended"
                  :smooth-streaming="true"
                  :reveal-initial="!!msg.isThinking && !msg.isComplete && !msg.isSuspended" />
              </div>
            </div>
          </template>
          </div>
        </div>

        <!-- 任务清单 / 后台任务胶囊：与右侧面板、侧栏聊天同一套展示 -->
        <TaskProgressDock v-if="taskProgress" class="shrink-0 select-text"
          :background="taskProgress.background" :checklist="taskProgress.checklist" :isDark="isDark"
          :executing="subStatus === 'running'" />
      </aside>
    </Transition>
  </Teleport>
</template>
