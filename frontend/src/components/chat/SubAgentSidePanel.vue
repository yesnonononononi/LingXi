<script setup lang="ts">
import SessionConnectionNotice from './SessionConnectionNotice.vue';
import type {StreamHealthState} from '../../views/chat/sessionEventStream';
import {computed, onUnmounted, ref, watch} from 'vue';
import type {ChatMessage, ChatTurn, SubItemStatus, SubSessionVO, ToolCallTrace} from '../../types/chat';
import {useCopyFeedback} from '../../composables/useCopyFeedback';
import {t} from '../../i18n';
import ChatMessageList from './ChatMessageList.vue';
import SessionContextUsage from './SessionContextUsage.vue';
import TaskProgressDock from './TaskProgressDock.vue';
import type {SubSessionTaskProgressState} from '../../views/chat/useSubSessionTaskProgress';
import {useChatScroll} from '../../views/chat/useChatScroll';
import {useSidePanelWidthGuard} from '../../composables/useSidePanelWidthGuard';

/** 默认及最小宽度配置 */
const DEFAULT_PANEL_WIDTH = 460;
const MIN_PANEL_WIDTH = 320;

const resolveStoredWidth = (): number => {
  try {
    const val = localStorage.getItem('lingxi-sub-panel-width');
    if (val) {
      const parsed = parseInt(val, 10);
      if (!isNaN(parsed) && parsed >= MIN_PANEL_WIDTH) {
        return parsed;
      }
    }
  } catch {
    // 忽略异常
  }
  return DEFAULT_PANEL_WIDTH;
};

const panelWidth = ref(resolveStoredWidth());
const isDragging = ref(false);

/** 面板根元素：宽度守卫要拿它的父元素（弹性行）实测宽度。 */
const shellRef = ref<HTMLElement | null>(null);
const { clampWidth } = useSidePanelWidthGuard(shellRef, panelWidth, MIN_PANEL_WIDTH);

let startX = 0;
let startWidth = 0;

const onMouseMove = (e: MouseEvent) => {
  if (!isDragging.value) return;
  panelWidth.value = clampWidth(startWidth + (startX - e.clientX));
};

const onMouseUp = () => {
  if (!isDragging.value) return;
  isDragging.value = false;
  document.body.style.cursor = '';
  document.body.style.userSelect = '';
  window.removeEventListener('mousemove', onMouseMove);
  window.removeEventListener('mouseup', onMouseUp);
  try {
    localStorage.setItem('lingxi-sub-panel-width', String(panelWidth.value));
  } catch {
    // 忽略异常
  }
};

const startResize = (e: MouseEvent) => {
  e.preventDefault();
  isDragging.value = true;
  startX = e.clientX;
  startWidth = panelWidth.value;
  document.body.style.cursor = 'col-resize';
  document.body.style.userSelect = 'none';
  window.addEventListener('mousemove', onMouseMove);
  window.addEventListener('mouseup', onMouseUp);
};

const handleResetWidth = () => {
  panelWidth.value = DEFAULT_PANEL_WIDTH;
  try {
    localStorage.setItem('lingxi-sub-panel-width', String(DEFAULT_PANEL_WIDTH));
  } catch {
    // 忽略异常
  }
};

onUnmounted(() => {
  window.removeEventListener('mousemove', onMouseMove);
  window.removeEventListener('mouseup', onMouseUp);
  document.body.style.cursor = '';
  document.body.style.userSelect = '';
});

export interface SubSessionItem {
  id: string | number;
  agentId?: string | number;
  agentName: string;
  task: string;
  prompt?: string;
  result?: string;
  /** 展示态：由后端 runStatus + lastOutcome 派生（见 utils/subSessionStatus.ts）；unknown 表示无法判定 */
  status: SubItemStatus;
  subSession?: SubSessionVO;
  tc?: ToolCallTrace;
}

/** 状态文案：7 态如实显示；idle/unknown 不再伪装成"完成" */
const statusLabel = (status: SubItemStatus, long = false): string => {
  if (status === 'running') return long ? t('chat.subAgent.statusRunningLong') : t('chat.subAgent.statusRunningShort');
  if (status === 'suspended') return long ? t('chat.subAgent.statusSuspendedLong') : t('chat.subAgent.statusSuspendedShort');
  if (status === 'failed') return long ? t('chat.subAgent.statusFailedLong') : t('chat.subAgent.statusFailedShort');
  if (status === 'cancelled') return long ? t('chat.subAgent.statusCancelledLong') : t('chat.subAgent.statusCancelledShort');
  if (status === 'completed') return long ? t('chat.subAgent.statusCompletedLong') : t('chat.subAgent.statusCompletedShort');
  if (status === 'idle') return long ? t('chat.subAgent.statusIdleLong') : t('chat.subAgent.statusIdleShort');
  return long ? t('chat.subAgent.statusUnknownLong') : t('chat.subAgent.statusUnknownShort');
};

const props = defineProps<{
  items: SubSessionItem[];
  activeSubId: string | number | null;
  activeSubSession?: SubSessionVO | null;
  taskProgress?: SubSessionTaskProgressState;
  subMessages?: ChatMessage[];
  /**
   * 子会话消息 → 所属回答组执行摘要 / 是否组尾 映射（与主会话同一分组规则）。
   * 仅组尾展示一次执行元信息；缺失或 execution 为 null 时隐藏，不伪造统计。
   */
  turnMap?: Map<ChatMessage, { turn: ChatTurn | null; isGroupTail: boolean }>;
  isLoadingMessages?: boolean;
  messagesError?: string;
  hasMoreSubMessages?: boolean;
  isLoadingMoreSubMessages?: boolean;
  isDark?: boolean;
  streamHealthState?: StreamHealthState;
  isOpen: boolean;
}>();

const emit = defineEmits<{
  (e: 'reconnect'): void;
  (e: 'selectOption', id: string | number | null): void;
  (e: 'toggleOpen'): void;
  (e: 'retryMessages'): void;
  (e: 'loadMoreMessages'): void;
  /** 以当前查看的子会话上下文开侧栏聊天（来源是子会话，侧栏自身仍是独立根）。 */
  (e: 'openSideChat'): void;
}>();

const subScrollLoaderRef = ref<InstanceType<typeof ChatMessageList> | null>(null);

// 复制反馈（子会话 id 键控；见 composables/useCopyFeedback.ts）
const { copiedKey: copiedId, copy: copyRaw } = useCopyFeedback();
const expandedTaskId = ref<Record<string, boolean>>({});

const handleCopyResult = (text: string, id: string | number) => {
  void copyRaw(text, id);
};

const toggleTaskExpand = (id: string | number) => {
  const key = String(id);
  expandedTaskId.value[key] = !expandedTaskId.value[key];
};

const {
  scrollToBottomForce: scrollToBottom,
  scrollToBottomIfAuto,
  handleMessagesScroll,
  handleMessagesWheel,
  handleTouchStart,
  handleTouchMove,
} = useChatScroll({ messagesContainerRef: subScrollLoaderRef });

const handleSelectCard = (id: string | number | null) => emit('selectOption', id);

// 加载态会隐藏正文；必须等正文挂载后定位，固定延迟无法覆盖慢请求和缓存重开。
watch([() => props.isOpen, () => props.activeSubId, () => props.isLoadingMessages, subScrollLoaderRef],
  ([open, id, loading]) => {
    if (open && id !== null && !loading) scrollToBottom();
  }, { flush: 'post', immediate: true });

/**
 * 流式跟随：子会话的流式更新走「按 id 原位替换」，消息条数不变，
 * 只 watch length 会漏掉整段流式期间的内容增长（气泡越长越看不到底部）。
 * 这里对「条数 + 末条消息的内容签名」建 computed 观察流式活跃度，
 * 并在用户未上翻时才跟随到底部。
 */
const lastMessageActivity = computed(() => {
  const msgs = props.subMessages || [];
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
    last.isComplete ? 1 : 0
  ].join('|');
});

watch(lastMessageActivity, () => {
  if (!props.isLoadingMessages && !props.isLoadingMoreSubMessages) scrollToBottomIfAuto();
});

const activeItem = computed(() => {
  if (props.activeSubId === null) return null;
  return props.items.find(it => String(it.id) === String(props.activeSubId)) || null;
});

defineExpose({
  scrollToBottom
});
</script>

<template>
  <Transition name="sub-panel">
  <div
    v-if="isOpen"
    ref="shellRef"
    class="sub-panel-shell relative shrink-0 h-full"
    :class="{ 'is-resizing': isDragging }"
    :style="{ '--sub-panel-width': `${panelWidth}px` }"
  >
  <aside
    :style="{ width: `${panelWidth}px` }"
    :class="[
      // 顶部让位：面板表面（含 border-l）铺到窗口顶，内容退到标题栏条带下方
      'relative shrink-0 border-l flex flex-col h-full z-20 backdrop-blur-md select-none lx-titlebar-inset',
      isDark ? 'bg-lx-panel-surface-strong/95 border-lx-border-subtle text-lx-secondary' : 'bg-lx-canvas-subtle/90 border-lx-border text-lx-primary-soft'
    ]"
  >
    <!-- 左边缘拖拽分割条 (Resize Handle) -->
    <div
      class="absolute -left-1.5 top-0 bottom-0 w-3 cursor-col-resize z-40 group flex items-center justify-center select-none"
      :title="t('chat.subAgent.resizeTip')"
      @mousedown="startResize"
      @dblclick="handleResetWidth"
    >
      <!-- 高亮中线指示器 -->
      <div
        class="w-[2px] h-full transition-colors duration-150"
        :class="[
          isDragging
            ? 'bg-lx-accent shadow-lx-glow-accent'
            : (isDark ? 'group-hover:bg-lx-accent-hover/80 bg-transparent' : 'group-hover:bg-lx-accent-hover/80 bg-transparent')
        ]"
      />
    </div>
    <!-- 2.1 当选中子会话时：展示该子代理的专属任务卡片与消息流 (图二/图三右侧排版) -->
    <div v-if="activeItem" class="flex flex-col h-full overflow-hidden">
      <!-- 顶部：标题与收束按钮 (去掉头像，名字为纯agentName无后缀，仅保留右侧向右按钮) -->
      <div :class="['px-4 py-3 border-b flex items-center justify-between shrink-0', isDark ? 'border-lx-border-subtle bg-lx-panel-surface-strong/80' : 'border-lx-border/80 bg-lx-surface-hover']">
        <div class="flex flex-1 items-center gap-2.5 min-w-0">
          <div class="min-w-0 flex-1">
            <div class="flex min-w-0 items-center gap-1.5" data-testid="sub-session-heading">
              <h3 class="min-w-0 text-xs font-semibold truncate">{{ activeItem.agentName }}</h3>
              <SessionContextUsage :session="activeSubSession ?? activeItem.subSession" :isDark="isDark" />
            </div>
            <p v-if="activeItem.task" class="text-lx-fs-sm text-lx-faint truncate mt-0.5">{{ activeItem.task }}</p>
          </div>
        </div>

        <div class="flex items-center gap-1 shrink-0">
          <!-- 侧栏聊天：以该子会话已提交的上下文开旁路对话（子会话同样支持，见侧栏契约 C1） -->
          <button
            data-testid="sub-session-side-chat"
            @click="emit('openSideChat')"
            :class="['p-1.5 rounded-lg border transition cursor-pointer text-lx-faint hover:text-lx-accent-hover', isDark ? 'border-lx-border-subtle hover:bg-lx-surface-hover' : 'border-lx-border hover:bg-lx-accent-soft']"
            :title="t('chat.sideChat.entryTip')"
          >
            <svg class="w-3.5 h-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24">
              <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M4 6.5A2.5 2.5 0 0 1 6.5 4h11A2.5 2.5 0 0 1 20 6.5v7a2.5 2.5 0 0 1-2.5 2.5H12l-4.5 3.5V16H6.5A2.5 2.5 0 0 1 4 13.5v-7Z" />
            </svg>
          </button>
          <!-- 返回成员列表：清空选中子会话，面板回到成员概览（此前只能收起整个面板，回不去列表） -->
          <button
            @click="emit('selectOption', null)"
            :class="['p-1.5 rounded-lg border transition cursor-pointer text-lx-faint hover:text-lx-accent-hover', isDark ? 'border-lx-border-subtle hover:bg-lx-surface-hover' : 'border-lx-border hover:bg-lx-accent-soft']"
            :title="t('chat.subAgent.backToList')"
          >
            <svg class="w-3.5 h-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24">
              <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M15 19l-7-7 7-7" />
            </svg>
          </button>
                    <!-- 收起整个侧边面板按钮 -->
          <button
            @click="emit('toggleOpen')"
            :class="['p-1.5 rounded-lg border transition cursor-pointer text-lx-muted hover:text-lx-accent', isDark ? 'border-lx-border-subtle hover:bg-lx-surface-hover' : 'border-lx-border hover:bg-lx-surface-sunken']"
            :title="t('chat.subAgent.collapsePanel')"
          >
            <svg class="w-3.5 h-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24">
              <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M9 5l7 7-7 7" />
            </svg>
          </button>
        </div>
      </div>

      <!-- 状态与用量指标栏 -->
      <div :class="['px-4 py-2 border-b text-lx-fs-sm flex items-center justify-between gap-2 select-none shrink-0', isDark ? 'border-lx-border-subtle bg-lx-panel-surface-strong/60 text-lx-faint' : 'border-lx-border-faint bg-lx-canvas-subtle/60 text-lx-muted']">
        <span class="flex items-center gap-1.5">
          <span class="w-1.5 h-1.5 rounded-full" :class="activeItem.status === 'running' ? 'bg-lx-warning animate-ping' : activeItem.status === 'completed' ? 'bg-lx-success' : 'bg-lx-surface-active'"></span>
          <span>{{ statusLabel(activeItem.status) }}</span>
        </span>
      </div>

        <SessionConnectionNotice :state="streamHealthState" @reconnect="emit('reconnect')" />

      <!-- 子会话消息轨迹正文 (使用与主消息列表完全一致的公共渲染组件) -->
      <div class="flex-1 overflow-hidden relative flex flex-col min-h-0 select-text">
        <div v-if="subMessages?.length && (isLoadingMessages || messagesError)" class="px-4 py-2 text-xs text-lx-muted" role="status">
          <span>{{ messagesError || t('chat.subAgent.loadingTrajectory') }}</span>
          <button v-if="messagesError" class="ml-2 underline" @click="emit('retryMessages')">{{ t('common.retry') }}</button>
        </div>
        <ChatMessageList
          ref="subScrollLoaderRef"
          data-testid="sub-session-messages"
          :messages="subMessages || []"
          :turnMap="turnMap"
          :taskRecipientName="activeSubSession?.name"
          :sessionId="activeSubSession?.id || activeItem.id"
          :isDark="isDark"
          :isLoading="isLoadingMessages && !subMessages?.length"
          :loadingText="t('chat.subAgent.loadingTrajectory')"
          :loadError="!subMessages?.length ? messagesError : undefined"
          :hasMore="hasMoreSubMessages"
          :isLoadingMore="isLoadingMoreSubMessages"
          :compact="true"
          @load="emit('loadMoreMessages')"
          @retryInitialLoad="emit('retryMessages')"
          @selectSubSession="(id) => emit('selectOption', id)"
          @scroll="handleMessagesScroll"
          @wheel.passive="handleMessagesWheel"
          @touchstart.passive="handleTouchStart"
          @touchmove.passive="handleTouchMove"
        />
      </div>
      <TaskProgressDock v-if="taskProgress" class="shrink-0 pt-3 select-text"
        :background="taskProgress.background" :checklist="taskProgress.checklist" :isDark="isDark"
        :executing="activeItem.status === 'running'" />
    </div>

    <!-- 2.2 未选中具体子会话时：展示全部成员 Options 概览列表 -->
    <div v-else class="flex flex-col h-full overflow-hidden">
      <!-- 面板顶栏：协作状态与折叠操作 -->
      <div :class="['px-4 py-3 border-b flex items-center justify-between shrink-0', isDark ? 'border-lx-border-subtle bg-lx-panel-surface-strong/80' : 'border-lx-border/80 bg-lx-surface-hover']">
        <div class="flex items-center gap-2.5 min-w-0">
          <div class="w-7 h-7 rounded-xl bg-gradient-to-tr from-lx-accent to-lx-accent flex items-center justify-center text-lx-primary shadow-xs shrink-0">
            <svg class="w-3.5 h-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
              <path stroke-linecap="round" stroke-linejoin="round" d="M17 20h5v-2a3 3 0 00-5.356-1.857M17 20H7m10 0v-2c0-.656-.126-1.283-.356-1.857M7 20H2v-2a3 3 0 015.356-1.857M7 20v-2c0-.656.126-1.283.356-1.857m0 0a5.002 5.002 0 019.288 0M15 7a3 3 0 11-6 0 3 3 0 016 0zm6 3a2 2 0 11-4 0 2 2 0 014 0zM7 10a2 2 0 11-4 0 2 2 0 014 0z" />
            </svg>
          </div>
          <div class="min-w-0">
            <div class="flex items-center gap-1.5">
              <h3 class="text-xs font-semibold truncate">{{ t('chat.subAgent.members') }}</h3>
              <span :class="['px-1.5 py-0.2 rounded-full text-lx-fs-xs font-mono font-medium', isDark ? 'bg-lx-accent/20 text-lx-accent' : 'bg-lx-accent-soft text-lx-accent']">
                {{ items.length }}
              </span>
            </div>
            <p class="text-lx-fs-sm text-lx-faint truncate">{{ t('chat.subAgent.membersHint') }}</p>
          </div>
        </div>

                <!-- 折叠面板按钮 -->
        <button
          @click="emit('toggleOpen')"
          :class="['p-1.5 rounded-lg border transition cursor-pointer text-lx-muted hover:text-lx-secondary', isDark ? 'border-lx-border-subtle hover:bg-lx-surface-hover' : 'border-lx-border hover:bg-lx-surface-sunken']"
          :title="t('chat.subAgent.collapsePanel')"
        >
          <svg class="w-3.5 h-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24">
            <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M9 5l7 7-7 7" />
          </svg>
        </button>
      </div>

      <!-- 滚动内容区（常驻 scrollbar-gutter: stable，避免子会话列表滚动条显隐导致内容横向跳动） -->
      <div class="flex-1 overflow-y-auto scrollbar-thin p-3 space-y-3 [scrollbar-gutter:stable]">
        <!-- 子 Agent Options 选项卡列表 -->
        <div
          v-for="(it, idx) in items"
          :key="it.id"
          @click="handleSelectCard(it.id)"
          :class="[
            'p-3 rounded-2xl border transition-all cursor-pointer select-none space-y-2',
            String(activeSubId) === String(it.id)
              ? (isDark ? 'border-lx-accent bg-lx-accent/15 ring-1 ring-lx-accent/40 shadow-sm' : 'border-lx-accent bg-lx-accent-soft/70 ring-1 ring-lx-accent-soft shadow-sm')
              : (isDark ? 'border-lx-border-subtle bg-lx-surface/60 hover:border-lx-border-subtle hover:bg-lx-surface-elevated/80' : 'border-lx-border bg-lx-surface hover:border-lx-accent-soft hover:bg-lx-accent-soft/30')
          ]"
        >
          <!-- 头部标签行：编号、名称、状态、Token -->
          <div class="flex items-center justify-between gap-2">
            <div class="flex items-center gap-2 min-w-0">
              <!-- 编号徽章 -->
              <div class="w-6 h-6 rounded-lg bg-gradient-to-tr from-lx-accent to-lx-info flex items-center justify-center text-lx-primary text-lx-fs-sm font-bold shrink-0 shadow-2xs">
                #{{ idx + 1 }}
              </div>
              <span class="font-semibold text-xs truncate" :class="String(activeSubId) === String(it.id) ? (isDark ? 'text-lx-accent' : 'text-lx-accent') : ''">
                {{ it.agentName }}
              </span>
            </div>

            <!-- 状态标签指示灯 -->
            <span
              :class="[
                'px-1.5 py-0.5 rounded-full text-lx-fs-xs font-medium flex items-center gap-1 shrink-0',
                (it.status === 'idle' || it.status === 'unknown') ? (isDark ? 'bg-lx-surface-active/15 text-lx-muted border border-lx-border-strong/30' : 'bg-lx-canvas-subtle text-lx-faint border border-lx-border') :
                it.status === 'running' ? (isDark ? 'bg-lx-warning/15 text-lx-warning border border-lx-warning/30' : 'bg-lx-warning-soft text-lx-warning border border-lx-warning-soft') :
                it.status === 'suspended' ? (isDark ? 'bg-lx-accent/15 text-lx-accent border border-lx-accent/30' : 'bg-lx-accent-soft text-lx-accent border border-lx-accent-soft') :
                (it.status === 'failed' || it.status === 'cancelled') ? (isDark ? 'bg-lx-danger/15 text-lx-danger border border-lx-danger/30' : 'bg-lx-danger-soft text-lx-danger border border-lx-danger-soft') :
                (isDark ? 'bg-lx-success/15 text-lx-success border border-lx-success/30' : 'bg-lx-success-soft text-lx-success border border-lx-success-soft')
              ]"
            >
              <span
                :class="[
                  'w-1.5 h-1.5 rounded-full',
                  (it.status === 'idle' || it.status === 'unknown') ? 'bg-lx-surface-active' :
                  it.status === 'running' ? 'bg-lx-warning animate-ping' :
                  it.status === 'suspended' ? 'bg-lx-accent' :
                  (it.status === 'failed' || it.status === 'cancelled') ? 'bg-lx-danger' : 'bg-lx-success'
                ]"
              ></span>
              <span>{{ statusLabel(it.status) }}</span>
            </span>
          </div>

          <!-- 任务目标标签 (指派任务) -->
          <div
            @click.stop="toggleTaskExpand(it.id)"
            :class="['p-2 rounded-xl text-xs space-y-1 cursor-pointer', isDark ? 'bg-lx-panel-surface' : 'bg-lx-canvas-subtle']"
            :title="t('chat.subAgent.expandTaskTip')"
          >
            <div class="flex items-center justify-between">
              <span class="px-1.5 py-0.2 rounded text-lx-fs-xs font-medium bg-lx-accent/15 text-lx-accent">
                                {{ t('chat.subAgent.assignedTask') }}
              </span>
            </div>
            <p :class="['text-xs text-lx-muted leading-relaxed', !expandedTaskId[String(it.id)] ? 'line-clamp-2' : 'whitespace-pre-wrap']">
              {{ it.task }}
            </p>
          </div>

          <!-- 底部操作与展示状态 -->
          <div class="flex items-center justify-between pt-1 text-xs">
            <div class="flex items-center gap-1">
              <span
                v-if="String(activeSubId) === String(it.id)"
                class="text-lx-fs-sm font-medium text-lx-accent flex items-center gap-1"
              >
                <svg class="w-3.5 h-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                  <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2.5" d="M5 13l4 4L19 7" />
                </svg>
                                {{ t('chat.subAgent.detailOnRight') }}
              </span>
              <span
                v-else
                class="text-lx-fs-sm text-lx-muted hover:text-lx-accent-hover flex items-center gap-1"
              >
                <span>{{ t('chat.subAgent.expandTrajectory') }}</span>
                <svg class="w-3 h-3" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                  <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M9 5l7 7-7 7" />
                </svg>
              </span>
            </div>

            <!-- 复制产出按钮 -->
            <button
              v-if="it.result"
              @click.stop="handleCopyResult(it.result, it.id)"
              :class="['p-1 rounded-lg border text-lx-muted hover:text-lx-secondary transition cursor-pointer', isDark ? 'border-lx-panel-border hover:bg-lx-panel-hover' : 'border-lx-border hover:bg-lx-surface-sunken']"
              :title="copiedId === it.id ? t('chat.subAgent.copiedOutput') : t('chat.subAgent.copyOutput')"
            >
              <svg class="w-3 h-3" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M8 16H6a2 2 0 01-2-2V6a2 2 0 012-2h8a2 2 0 012 2v2m-6 12h8a2 2 0 002-2v-8a2 2 0 00-2-2h-8a2 2 0 00-2 2v8a2 2 0 002 2z" />
              </svg>
            </button>
          </div>
        </div>
      </div>
    </div>
  </aside>
  </div>
  </Transition>
</template>

<style scoped>
.sub-panel-shell {
  width: var(--sub-panel-width);
  transition: width 200ms ease-out;
}

.sub-panel-shell.is-resizing {
  transition: none;
}

.sub-panel-enter-active,
.sub-panel-leave-active {
  overflow: hidden;
  pointer-events: none;
  transition: width 320ms cubic-bezier(0.22, 1, 0.36, 1);
}

.sub-panel-enter-active > aside,
.sub-panel-leave-active > aside {
  transition: opacity 240ms ease, transform 320ms cubic-bezier(0.22, 1, 0.36, 1);
}

.sub-panel-enter-from,
.sub-panel-leave-to {
  width: 0;
}

.sub-panel-enter-from > aside,
.sub-panel-leave-to > aside {
  opacity: 0;
  transform: translateX(20px);
}

@media (prefers-reduced-motion: reduce) {
  .sub-panel-shell,
  .sub-panel-enter-active,
  .sub-panel-leave-active,
  .sub-panel-enter-active > aside,
  .sub-panel-leave-active > aside {
    transition: none;
  }
}
</style>
