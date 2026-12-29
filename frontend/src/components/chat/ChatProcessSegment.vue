<script setup lang="ts">
import {computed, onBeforeUnmount, provide, ref, watch} from 'vue';
import type {ChatMessage, ChatTurn} from '../../types/chat';
import type {ProcessSegmentView} from '../../utils/processViewModel';
import {PROCESS_SEGMENT_SCROLL_KEY} from '../../types/processScroll';
import CollapseTransition from '../common/CollapseTransition.vue';
import ProcessDetails from './ProcessDetails.vue';
import {useStreamStickyScroll} from '../../composables/useStreamStickyScroll';
import {t} from '../../i18n';

const props = withDefaults(defineProps<{
  /** 视图模型：段事实 + 呈现模式 + 折叠行文案，全部由 ChatMessageItem 的纯函数层算好。 */
  view: ProcessSegmentView;
  message: ChatMessage;
  turn?: ChatTurn | null;
  visible?: boolean;
  /**
   * 回答级「当前扫光位置」：整组过程里只有一段为 true（由 `deriveProcessViews` 裁决）。
   *
   * <p>扫光**不再**看 `mode`：多段 live 并存是正确的事实（旧段已收尾但段内工具仍在跑），
   * 但「此刻还在动」这条信号整组只能有一个，否则同一回答里会同时闪三四道扫光。</p>
   */
  sweep?: boolean;
  /** 延迟由 CSS 控制，避免短空窗闪烁和异步回调持有旧消息。 */
  awaitModel?: boolean;
  sessionId?: string | number;
  isDark: boolean;
}>(), { visible: true, sweep: false, awaitModel: false });
// 组件只剩「解引用 + 本地折叠状态」，不含任何判据。
const segment = computed(() => props.view.segment);
const mode = computed(() => props.view.mode);
const expanded = ref(false);
const detailsBox = ref<HTMLElement | null>(null);
const processDetailsRef = ref<{handleScroll: () => boolean} | null>(null);
const streamScroll = useStreamStickyScroll({
  streamSignature: () => String(segment.value.detailItems.length),
  boxIds: () => ['details'],
  // 只有正在运行的过程段才默认贴底；已结束的历史段展开后应从头读，不被 ResizeObserver 拽回最底。
  shouldStickOnMount: () => mode.value === 'live',
});
const detailsFollowBottom = computed(() => mode.value === 'live' && streamScroll.isFollowing('details'));
const handleDetailsScroll = (event: Event): void => {
  if (processDetailsRef.value?.handleScroll()) return;
  streamScroll.handleScroll('details', event);
};
let contentObserver: ResizeObserver | null = null;
// 外框限高后尺寸不再增长，必须同时观察内部内容才能跟随流式排版。
watch(detailsBox, box => {
  contentObserver?.disconnect();
  streamScroll.setBoxRef('details', box);
  if (!box || typeof ResizeObserver === 'undefined') return;
  contentObserver = new ResizeObserver(() => {
    if (streamScroll.isFollowing('details')) streamScroll.scrollToBottom('details');
  });
  contentObserver.observe(box);
  if (box.firstElementChild) contentObserver.observe(box.firstElementChild);
}, {flush: 'post'});
onBeforeUnmount(() => contentObserver?.disconnect());
/**
 * 段内 renderer（工具详情、思考行）的展开/折叠会改变本框内容高度，但那是用户手势而不是流式增量。
 * 交给它们一条「暂停自动贴底」的通道：否则展开的那一帧上面的 ResizeObserver 就贴底，把刚展开的
 * 内容顶出视野（现象：点开详情，框停在最下方，看不到卡片开头）。
 */
provide(PROCESS_SEGMENT_SCROLL_KEY, {
  pauseAutoFollow: () => streamScroll.pauseFollowing('details'),
});
const headline = computed(() => props.view.headline);
// 标题/预览/状态全部来自视图模型，组件只决定排版：长正文右对齐溢出，短值截断。
const title = computed(() => headline.value.title);
const preview = computed(() => headline.value.preview);
const statusLabel = computed(() => headline.value.status);
const previewIsText = computed(() => headline.value.previewKind === 'text');
/**
 * 轮次是否仍在运行 —— 与原来传给 `ProcessDetails` 的 `turn` 判定逐字等价：
 * 有 turn 时看 `turn.status`，无 turn 时看 `message.isComplete !== true`。
 */
const isRunningTurn = computed(() => props.turn
  ? props.turn.status === 'RUNNING' || props.turn.status === 'ACCEPTED'
  : props.message.isComplete !== true);
/** 段标题扫光：仅整组当前活跃段、轮次真正在跑且未挂起时才播放。 */
const sweepActive = computed(() => props.sweep && isRunningTurn.value && !props.message.isSuspended);
/**
 * 展开后的工作态：用户点开这一段就是来看它此刻在做的事，标题行不再只是「最新一步」。
 * 只对仍在进行的段成立（mode live + 轮次在跑 + 未挂起）——暂停与已收尾的段展开是在读历史，
 * 这时摘要才是事实。
 */
const workingExpanded = computed(() => expanded.value && mode.value === 'live'
  && isRunningTurn.value && !props.message.isSuspended);
/** 标题行让位给状态文案：空窗等待（awaitModel）或展开工作态，共用同一槽位与同一份扫光。 */
const headlineYield = computed(() => props.awaitModel || workingExpanded.value);
/** 状态文案：展开工作态只说「正在工作中」；只在空窗等待时才说「正在等待模型响应」。 */
const awaitingLabel = computed(() => (workingExpanded.value
  ? t('chat.message.working')
  : t('chat.message.awaitModelResponse')));
</script>

<template>
  <div class="w-full min-w-0" data-testid="process-segment" data-slot="process-segment" :data-segment-id="segment.id"
    :data-process-mode="mode">
    <!-- 按钮名称描述展开对象，避免摘要让位后仍通过无障碍名称残留旧内容。 -->
    <button type="button" data-testid="process-segment-toggle" :aria-expanded="expanded"
      :aria-label="t('chat.message.process')"
      class="flex w-full min-w-0 items-center gap-2 py-1 text-left text-lx-fs-md cursor-pointer group text-lx-muted hover:text-lx-secondary"
      @click="expanded = !expanded">
      <svg class="h-3.5 w-3.5 shrink-0 transition-transform" :class="expanded ? 'rotate-90' : ''"
        viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true">
        <path stroke-linecap="round" stroke-linejoin="round" d="m9 5 7 7-7 7" />
      </svg>
      <!-- 身份变化只重建标题槽，防止新消息继承旧动画；折叠选择仍留在段组件。 -->
      <span :key="JSON.stringify([sessionId, message.id, message.turnId, segment.id])"
        class="min-w-0 flex-1" data-testid="process-segment-headline">
        <span class="lx-process-headline"
          :class="{ 'lx-awaiting-model': headlineYield, 'lx-process-headline--instant': workingExpanded }">
          <span class="lx-process-summary flex min-w-0 items-center gap-2" data-testid="process-segment-summary">
            <!-- 扫光只能裁切标题自身，放到父容器会重新绘出预览中已被截断的文字。 -->
            <span class="min-w-0 max-w-[60%] truncate font-medium" data-testid="process-segment-title"
              :class="{ 'lx-sweep-text': sweepActive }">{{ title }}</span>
            <span v-if="preview" class="min-w-0 flex-1 overflow-hidden whitespace-nowrap"
              :class="previewIsText ? 'flex justify-end' : ''"
              data-testid="process-segment-preview">
              <span :class="previewIsText ? 'shrink-0 min-w-full text-left' : 'block truncate'">{{ preview }}</span>
            </span>
            <span v-if="statusLabel" class="shrink-0 max-w-[40%] truncate text-lx-fs-sm text-lx-warning dark:text-lx-warning"
              data-testid="process-segment-status">{{ statusLabel }}</span>
          </span>
          <span v-if="headlineYield" class="lx-process-waiting min-w-0 truncate font-medium" data-testid="process-segment-await"
            role="status">
            <span class="inline-block max-w-full truncate align-bottom lx-sweep-text">{{ awaitingLabel }}</span>
          </span>
        </span>
      </span>
    </button>
    <CollapseTransition>
      <div v-if="visible && expanded">
        <!-- 间距放在被度量容器内部，避免 margin-top 在首帧先跳 4px 再开始高度过渡。 -->
        <div class="h-1" aria-hidden="true" />
        <!-- 滚动框与动画层分开，避免折叠动画按全部内容高度测量而撑开页面。
             刻意**不写** `overscroll-*-contain`：滚到框底后继续下滑必须把滚动链交给外层对话区，
             否则鼠标停在过程区里就等于被锁死（得先把指针挪出去才能继续读下文）。
             程序贴底只写 scrollTop，不产生用户手势，不会顺带把外层拽走，所以这里不需要靠
             contain 来防串。 -->
        <div class="max-h-[min(480px,70dvh)] overflow-y-auto [contain:layout_style] pl-3 pr-2 border-l border-lx-border dark:border-lx-border-subtle"
          ref="detailsBox" data-testid="process-segment-details" tabindex="0" :aria-label="t('chat.message.process')"
          @scroll.self="handleDetailsScroll">
          <ProcessDetails ref="processDetailsRef" :items="segment.detailItems" :is-dark="isDark" :session-id="sessionId"
            :file-edits="message.fileEdits" :is-message-complete="message.isComplete"
            :message-is-suspended="Boolean(message.isSuspended)" :is-running-turn="isRunningTurn"
            :scroll-container="detailsBox" :follow-bottom="detailsFollowBottom" />
        </div>
      </div>
    </CollapseTransition>
  </div>
</template>
