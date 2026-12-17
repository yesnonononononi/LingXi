<script setup lang="ts">
/**
 * 工作流运行态内联节点检查器（三段式：固定顶栏遥测条 + 底线分段器 + 执行过程/只读审查/交付摘要）。
 *
 * <p>严格继承 {@code --file-*} 中性墨阶与 {@code --lx-*} 语义令牌，遵循无 AI 味工艺约定：
 * 无渐变、无粗彩竖条卡片、无假统计宫格，支持画布内全宽专注态切换与 {@code Esc} 返回画布。</p>
 */
import {computed, nextTick, onBeforeUnmount, onMounted, ref, watch} from 'vue';
import {
  ArrowLeft01Icon,
  ArrowExpand01Icon,
  ArrowShrink01Icon,
  PanelRightCloseIcon,
} from '@hugeicons/core-free-icons';
import {HugeiconsIcon, type IconArray} from '@hugeicons/vue';
import {useCopyFeedback} from '../../../composables/useCopyFeedback';
import type {ChildSessionTranscriptState} from '../../../views/chat/useChildSessionTranscript';
import type {StreamHealthState} from '../../../views/chat/sessionEventStream';
import type {WorkflowJudgeDecision, WorkflowNodeRunVO} from '../../../types/workflow';
import {WORKFLOW_NODE_STATUS_KEYS} from '../../../types/workflow';
import type {WorkflowNodeJudgeRecord} from '../../../types/workflowEvent';
import {t} from '../../../i18n';
import CopyStateIcon from '../../common/CopyStateIcon.vue';
import MarkdownRenderer from '../MarkdownRenderer.vue';
import WorkflowNodeJudgeTimeline from './WorkflowNodeJudgeTimeline.vue';
import WorkflowNodeTranscript from './WorkflowNodeTranscript.vue';
import {formatWorkflowDuration, formatWorkflowTokens} from './workflowFormat';

type InspectorTabId = 'process' | 'judge' | 'summary';

const props = withDefaults(defineProps<{
  nodeRun: WorkflowNodeRunVO | null;
  nodeCode: string;
  judgeRecords: WorkflowNodeJudgeRecord[];
  isJudging: boolean;
  awaitingDecision: boolean;
  deciding: boolean;
  transcript: ChildSessionTranscriptState;
  streamHealthState?: StreamHealthState;
  isDark?: boolean;
  focused?: boolean;
}>(), {
  streamHealthState: undefined,
  isDark: false,
  focused: false,
});

const emit = defineEmits<{
  (e: 'collapse'): void;
  (e: 'toggleFocus'): void;
  (e: 'decide', decision: WorkflowJudgeDecision): void;
  (e: 'reconnect'): void;
}>();

const activeTab = ref<InspectorTabId>('process');
const outputViewMode = ref<'rendered' | 'raw'>('rendered');
const tabRefs = ref<Array<HTMLButtonElement | null>>([]);
const { copiedKey, copy } = useCopyFeedback();

const tabs: readonly InspectorTabId[] = ['process', 'judge', 'summary'];

watch(
  () => props.nodeRun?.id ?? null,
  () => {
    activeTab.value = 'process';
    outputViewMode.value = 'rendered';
  },
);

const statusText = computed(() => {
  const node = props.nodeRun;
  if (!node) return '';
  if (props.isJudging) return t('filePreview.workflowStatusJudging');
  const key = WORKFLOW_NODE_STATUS_KEYS[node.status];
  return key ? t(key) : t('filePreview.workflowStatusUnknown');
});

const statusToneClass = computed(() => {
  const node = props.nodeRun;
  if (!node) return '';
  if (props.isJudging) return 'is-judging';
  return `is-${node.status.toLowerCase()}`;
});

const tokenMetricText = computed(() => {
  const node = props.nodeRun;
  if (!node) return '';
  const inputVal = Number(node.inputTokens || 0);
  const outputVal = Number(node.outputTokens || 0);
  if (inputVal <= 0 && outputVal <= 0) return '';
  return `${formatWorkflowTokens(node.inputTokens)} / ${formatWorkflowTokens(node.outputTokens)} tok`;
});

const durationMetricText = computed(() => {
  const duration = props.nodeRun?.durationMs;
  if (duration == null || duration === '') return '';
  return formatWorkflowDuration(duration);
});

const telemetryParts = computed<string[]>(() => {
  const node = props.nodeRun;
  if (!node) return [];
  const parts: string[] = [];
  if (node.agentName) parts.push(node.agentName);
  if (node.execCount > 0) {
    parts.push(t('filePreview.workflowInspectorExecCount', { count: node.execCount }));
  }
  if (durationMetricText.value) parts.push(durationMetricText.value);
  if (tokenMetricText.value) parts.push(tokenMetricText.value);
  return parts;
});

const tabLabel = (id: InspectorTabId): string => {
  if (id === 'process') return t('filePreview.workflowInspectorTabProcess');
  if (id === 'judge') return t('filePreview.workflowInspectorTabJudge');
  return t('filePreview.workflowInspectorTabSummary');
};

const onTabKeydown = (event: KeyboardEvent, currentIndex: number): void => {
  let nextIndex = currentIndex;
  if (event.key === 'ArrowRight') nextIndex = (currentIndex + 1) % tabs.length;
  else if (event.key === 'ArrowLeft') nextIndex = (currentIndex - 1 + tabs.length) % tabs.length;
  else if (event.key === 'Home') nextIndex = 0;
  else if (event.key === 'End') nextIndex = tabs.length - 1;
  else return;

  event.preventDefault();
  activeTab.value = tabs[nextIndex];
  void nextTick(() => tabRefs.value[nextIndex]?.focus());
};

const handleWindowKeydown = (event: KeyboardEvent): void => {
  if (event.key !== 'Escape' || !props.focused || event.defaultPrevented) return;
  event.preventDefault();
  emit('toggleFocus');
};

onMounted(() => {
  window.addEventListener('keydown', handleWindowKeydown, { capture: true });
});

onBeforeUnmount(() => {
  window.removeEventListener('keydown', handleWindowKeydown, { capture: true });
});
</script>

<template>
  <div class="wf-inspector" :class="{ 'is-focused': focused }">
    <template v-if="nodeRun">
      <header class="wf-inspector-head">
        <div class="wf-inspector-title-row">
          <button
            v-if="focused"
            type="button"
            class="wf-back-btn"
            @click="emit('toggleFocus')"
          >
            <HugeiconsIcon :icon="(ArrowLeft01Icon as IconArray)" :size="14" :stroke-width="2" aria-hidden="true" />
            <span>{{ t('filePreview.workflowInspectorBackToCanvas') }}</span>
          </button>

          <div class="wf-inspector-heading-group">
            <span class="wf-inspector-code">{{ nodeCode }}</span>
            <h2 class="wf-inspector-title">{{ nodeRun.title }}</h2>
          </div>

          <div class="wf-inspector-head-actions">
            <button
              type="button"
              class="wf-icon-btn"
              :title="focused ? t('filePreview.workflowInspectorRestoreSplit') : t('filePreview.workflowInspectorFocusMode')"
              :aria-label="focused ? t('filePreview.workflowInspectorRestoreSplit') : t('filePreview.workflowInspectorFocusMode')"
              @click="emit('toggleFocus')"
            >
              <HugeiconsIcon
                :icon="((focused ? ArrowShrink01Icon : ArrowExpand01Icon) as IconArray)"
                :size="15"
                :stroke-width="1.8"
                aria-hidden="true"
              />
            </button>
            <button
              type="button"
              class="wf-icon-btn"
              :title="t('filePreview.workflowDetailCollapse')"
              :aria-label="t('filePreview.workflowDetailCollapse')"
              @click="emit('collapse')"
            >
              <HugeiconsIcon :icon="(PanelRightCloseIcon as IconArray)" :size="16" :stroke-width="1.8" aria-hidden="true" />
            </button>
          </div>
        </div>

        <div class="wf-telemetry-strip" :class="statusToneClass">
          <span class="wf-telemetry-status">
            <span class="wf-telemetry-dot" aria-hidden="true" />
            <span>{{ statusText }}</span>
          </span>
          <template v-for="(part, idx) in telemetryParts" :key="`${idx}-${part}`">
            <span class="wf-telemetry-sep" aria-hidden="true">·</span>
            <span class="wf-telemetry-item">{{ part }}</span>
          </template>
        </div>

        <div v-if="awaitingDecision" class="wf-decision-bar" role="status">
          <p class="wf-decision-text">
            {{ nodeRun.errMsg || t('filePreview.workflowJudgeHint', { title: nodeRun.title }) }}
          </p>
          <div class="wf-decision-actions">
            <button
              type="button"
              class="wf-decision-btn is-primary"
              :disabled="deciding"
              @click="emit('decide', 'CONTINUE_SUCCESS')"
            >{{ t('filePreview.workflowJudgeContinueSuccess') }}</button>
            <button
              type="button"
              class="wf-decision-btn"
              :disabled="deciding"
              @click="emit('decide', 'ROUTE_FAIL')"
            >{{ t('filePreview.workflowJudgeRouteFail') }}</button>
            <button
              type="button"
              class="wf-decision-btn"
              :disabled="deciding"
              @click="emit('decide', 'RETRY_JUDGE')"
            >{{ t('filePreview.workflowJudgeRetry') }}</button>
            <button
              type="button"
              class="wf-decision-btn is-danger"
              :disabled="deciding"
              @click="emit('decide', 'TERMINATE')"
            >{{ t('filePreview.workflowJudgeTerminate') }}</button>
          </div>
        </div>

        <div
          class="wf-tablist"
          role="tablist"
          :aria-label="t('filePreview.workflowNodeDetail')"
        >
          <button
            v-for="(tabId, idx) in tabs"
            :key="tabId"
            :ref="el => { tabRefs[idx] = el as HTMLButtonElement | null; }"
            type="button"
            role="tab"
            class="wf-tab"
            :aria-selected="activeTab === tabId"
            :tabindex="activeTab === tabId ? 0 : -1"
            @click="activeTab = tabId"
            @keydown="onTabKeydown($event, idx)"
          >
            <span>{{ tabLabel(tabId) }}</span>
            <span
              v-if="tabId === 'judge' && judgeRecords.length > 0"
              class="wf-tab-count"
            >{{ judgeRecords.length }}</span>
            <span
              v-if="tabId === 'judge' && isJudging"
              class="wf-tab-judging-dot"
              aria-hidden="true"
            />
          </button>
        </div>
      </header>

      <div class="wf-inspector-body" role="tabpanel">
        <WorkflowNodeTranscript
          v-if="activeTab === 'process'"
          :subSessionId="nodeRun.subSessionId"
          :subSession="transcript.viewingSubSession.value"
          :messages="transcript.messages.value"
          :turnMap="transcript.turnMap.value"
          :nodeStatus="nodeRun.status"
          :isDark="isDark"
          :isLoading="transcript.isLoading.value"
          :loadError="transcript.loadError.value"
          :hasMore="transcript.hasMore.value"
          :isLoadingMore="transcript.isLoadingMore.value"
          :loadMoreError="transcript.loadMoreError.value"
          :streamHealthState="streamHealthState"
          @loadMore="transcript.loadMore"
          @retry="transcript.retry"
          @reconnect="emit('reconnect')"
        />

        <WorkflowNodeJudgeTimeline
          v-else-if="activeTab === 'judge'"
          :records="judgeRecords"
          :hasFailBranch="nodeRun.nextIdIfFail !== null"
        />

        <div v-else class="wf-summary-pane">
          <div v-if="nodeRun.errMsg" class="wf-summary-error">
            <span class="wf-summary-label">{{ t('filePreview.workflowNodeError') }}</span>
            <pre class="wf-summary-error-pre">{{ nodeRun.errMsg }}</pre>
          </div>

          <section v-if="nodeRun.output" class="wf-summary-section">
            <div class="wf-summary-section-head">
              <span class="wf-summary-label">{{ t('filePreview.workflowNodeOutput') }}</span>
              <div class="wf-summary-tools">
                <div class="wf-mode-toggle" role="group">
                  <button
                    type="button"
                    class="wf-mode-btn"
                    :aria-pressed="outputViewMode === 'rendered'"
                    @click="outputViewMode = 'rendered'"
                  >{{ t('filePreview.workflowSummaryRendered') }}</button>
                  <button
                    type="button"
                    class="wf-mode-btn"
                    :aria-pressed="outputViewMode === 'raw'"
                    @click="outputViewMode = 'raw'"
                  >{{ t('filePreview.workflowSummaryRaw') }}</button>
                </div>
                <button
                  type="button"
                  class="wf-copy-btn"
                  :title="copiedKey === nodeRun.id ? t('common.copied') : t('filePreview.workflowSummaryCopy')"
                  @click="copy(nodeRun.output, nodeRun.id)"
                >
                  <CopyStateIcon :copied="copiedKey === nodeRun.id" iconClass="w-3 h-3" />
                </button>
              </div>
            </div>

            <div v-if="outputViewMode === 'rendered'" class="wf-summary-markdown">
              <MarkdownRenderer :content="nodeRun.output" :isDark="isDark" />
            </div>
            <pre v-else class="wf-summary-raw">{{ nodeRun.output }}</pre>
          </section>

          <p v-else-if="!nodeRun.errMsg" class="wf-summary-empty">
            {{ t('filePreview.workflowSummaryNoOutput') }}
          </p>

          <details v-if="nodeRun.task" class="wf-summary-task-details">
            <summary class="wf-summary-task-toggle">{{ t('filePreview.workflowFrozenTask') }}</summary>
            <pre class="wf-summary-raw">{{ nodeRun.task }}</pre>
          </details>

          <details v-if="nodeRun.acceptanceCriteria" class="wf-summary-task-details">
            <summary class="wf-summary-task-toggle">{{ t('filePreview.workflowFrozenAcceptanceCriteria') }}</summary>
            <pre class="wf-summary-raw">{{ nodeRun.acceptanceCriteria }}</pre>
          </details>
        </div>
      </div>
    </template>

    <div v-else class="wf-inspector-empty-wrap">
      <header class="wf-inspector-empty-head">
        <span class="wf-inspector-empty-label">{{ t('filePreview.workflowNodeDetail') }}</span>
        <button
          type="button"
          class="wf-icon-btn"
          :title="t('filePreview.workflowDetailCollapse')"
          :aria-label="t('filePreview.workflowDetailCollapse')"
          @click="emit('collapse')"
        >
          <HugeiconsIcon :icon="(PanelRightCloseIcon as IconArray)" :size="16" :stroke-width="1.8" aria-hidden="true" />
        </button>
      </header>
      <p class="wf-inspector-empty">{{ t('filePreview.workflowDetailEmpty') }}</p>
    </div>
  </div>
</template>

<style scoped>
.wf-inspector {
  display: flex;
  flex: 1 1 0%;
  flex-direction: column;
  min-width: 0;
  min-height: 0;
  background: var(--file-bg, var(--lx-surface));
  color: var(--file-ink, var(--lx-text-primary));
}

.wf-inspector-head {
  display: flex;
  flex: none;
  flex-direction: column;
  gap: 8px;
  padding: 12px 12px 0 16px;
  border-bottom: 1px solid var(--file-line, var(--lx-border-subtle));
  background: var(--file-bg, var(--lx-surface));
}

.wf-inspector-title-row {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

.wf-back-btn {
  display: inline-flex;
  flex: none;
  align-items: center;
  gap: 4px;
  padding: 4px 8px;
  border: 1px solid var(--file-line, var(--lx-border-subtle));
  border-radius: 6px;
  background: var(--file-tab, var(--lx-surface-sunken));
  color: var(--file-ink, var(--lx-text-primary));
  font-size: var(--lx-font-size-sm, 11px);
  font-weight: 600;
  cursor: pointer;
}

.wf-back-btn:hover {
  border-color: var(--file-focus, var(--lx-border-focus));
}

.wf-inspector-heading-group {
  display: flex;
  flex: 1 1 0%;
  align-items: baseline;
  gap: 8px;
  min-width: 0;
}

.wf-inspector-code {
  flex: none;
  font-family: var(--font-lx-code, ui-monospace, SFMono-Regular, Menlo, monospace);
  font-size: var(--lx-font-size-sm, 11px);
  font-variant-numeric: tabular-nums;
  color: var(--file-muted, var(--lx-text-muted));
}

.wf-inspector-title {
  margin: 0;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--lx-font-size-xl, 14px);
  font-weight: 600;
  line-height: 20px;
  text-wrap: balance;
  color: var(--file-ink, var(--lx-text-primary));
}

.wf-inspector-head-actions {
  display: flex;
  flex: none;
  align-items: center;
  gap: 4px;
}

.wf-icon-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 28px;
  height: 28px;
  padding: 0;
  border: 0;
  border-radius: 6px;
  background: transparent;
  color: var(--file-muted, var(--lx-text-muted));
  cursor: pointer;
  transition: background-color 140ms ease, color 140ms ease;
}

.wf-icon-btn:hover {
  background: var(--file-tab, var(--lx-surface-sunken));
  color: var(--file-ink, var(--lx-text-primary));
}

.wf-icon-btn:focus-visible,
.wf-back-btn:focus-visible,
.wf-tab:focus-visible,
.wf-decision-btn:focus-visible,
.wf-mode-btn:focus-visible,
.wf-copy-btn:focus-visible {
  outline: 2px solid var(--file-focus, var(--lx-border-focus));
  outline-offset: 2px;
}

.wf-telemetry-strip {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px 6px;
  min-width: 0;
  font-size: var(--lx-font-size-sm, 11px);
  line-height: 16px;
  font-variant-numeric: tabular-nums;
  color: var(--file-muted, var(--lx-text-muted));
}

.wf-telemetry-status {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-weight: 600;
  color: var(--file-ink, var(--lx-text-primary));
}

.wf-telemetry-dot {
  width: 6px;
  height: 6px;
  border-radius: 9999px;
  background: var(--file-muted, var(--lx-text-muted));
  flex: none;
}

.wf-telemetry-strip.is-running .wf-telemetry-dot {
  background: var(--file-ink, var(--lx-text-primary));
  animation: wf-telemetry-pulse 1.1s ease-in-out infinite;
}

.wf-telemetry-strip.is-judging .wf-telemetry-status,
.wf-telemetry-strip.is-suspended .wf-telemetry-status,
.wf-telemetry-strip.is-awaiting_judge_decision .wf-telemetry-status {
  color: var(--lx-warning);
}

.wf-telemetry-strip.is-judging .wf-telemetry-dot,
.wf-telemetry-strip.is-suspended .wf-telemetry-dot,
.wf-telemetry-strip.is-awaiting_judge_decision .wf-telemetry-dot {
  background: var(--lx-warning);
}

.wf-telemetry-strip.is-succeeded .wf-telemetry-status {
  color: var(--lx-success);
}

.wf-telemetry-strip.is-succeeded .wf-telemetry-dot {
  background: var(--lx-success);
}

.wf-telemetry-strip.is-failed .wf-telemetry-status,
.wf-telemetry-strip.is-interrupted .wf-telemetry-status {
  color: var(--lx-danger);
}

.wf-telemetry-strip.is-failed .wf-telemetry-dot,
.wf-telemetry-strip.is-interrupted .wf-telemetry-dot {
  background: var(--lx-danger);
}

@keyframes wf-telemetry-pulse {
  0%,
  100% {
    opacity: 0.35;
  }
  50% {
    opacity: 1;
  }
}

.wf-telemetry-sep {
  color: var(--file-line, var(--lx-border-subtle));
}

.wf-telemetry-item {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.wf-decision-bar {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 8px 10px;
  border: 1px solid var(--lx-warning);
  border-radius: 6px;
  background: var(--file-tab, var(--lx-surface-sunken));
}

.wf-decision-text {
  margin: 0;
  font-size: var(--lx-font-size-md, 12px);
  line-height: 1.45;
  color: var(--file-ink-hover, var(--lx-text-secondary));
  text-wrap: pretty;
}

.wf-decision-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.wf-decision-btn {
  padding: 4px 10px;
  border: 1px solid var(--file-line, var(--lx-border-subtle));
  border-radius: 6px;
  background: var(--file-bg, var(--lx-surface));
  color: var(--file-ink, var(--lx-text-primary));
  font-size: var(--lx-font-size-sm, 11px);
  font-weight: 600;
  cursor: pointer;
}

.wf-decision-btn.is-primary {
  border-color: var(--file-ink, var(--lx-accent));
  background: var(--file-ink, var(--lx-accent));
  color: var(--file-ink-contrast, var(--lx-text-on-accent));
}

.wf-decision-btn.is-danger {
  color: var(--lx-danger);
}

.wf-decision-btn:disabled {
  opacity: 0.45;
  cursor: default;
}

.wf-tablist {
  display: flex;
  align-items: center;
  gap: 16px;
  margin-top: 2px;
}

.wf-tab {
  position: relative;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 6px 0 9px;
  border: 0;
  background: transparent;
  color: var(--file-muted, var(--lx-text-muted));
  font-size: var(--lx-font-size-md, 12px);
  font-weight: 500;
  cursor: pointer;
  transition: color 140ms ease;
}

.wf-tab:hover {
  color: var(--file-ink, var(--lx-text-primary));
}

.wf-tab[aria-selected='true'] {
  color: var(--file-ink, var(--lx-text-primary));
  font-weight: 600;
}

.wf-tab[aria-selected='true']::after {
  content: '';
  position: absolute;
  right: 0;
  bottom: 0;
  left: 0;
  height: 2px;
  background: var(--file-ink, var(--lx-text-primary));
}

.wf-tab-count {
  font-family: var(--font-lx-code, ui-monospace, SFMono-Regular, Menlo, monospace);
  font-size: var(--lx-font-size-sm, 11px);
  font-variant-numeric: tabular-nums;
  color: var(--file-muted, var(--lx-text-muted));
}

.wf-tab-judging-dot {
  width: 6px;
  height: 6px;
  border-radius: 9999px;
  background: var(--lx-warning);
  animation: wf-telemetry-pulse 1.1s ease-in-out infinite;
}

.wf-inspector-body {
  display: flex;
  flex: 1 1 0%;
  flex-direction: column;
  min-width: 0;
  min-height: 0;
  overflow: hidden;
}

.wf-summary-pane {
  display: flex;
  flex: 1 1 0%;
  flex-direction: column;
  gap: 16px;
  min-width: 0;
  min-height: 0;
  padding: 16px;
  overflow: auto;
}

.wf-summary-error {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 10px 12px;
  border: 1px solid var(--lx-danger-border);
  border-radius: 6px;
  background: var(--lx-danger-soft);
}

.wf-summary-error-pre {
  margin: 0;
  font-family: var(--font-lx-code, ui-monospace, SFMono-Regular, Menlo, monospace);
  font-size: var(--lx-font-size-sm, 11px);
  line-height: 1.5;
  color: var(--lx-danger);
  white-space: pre-wrap;
  word-break: break-word;
}

.wf-summary-section {
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
}

.wf-summary-section-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.wf-summary-label {
  font-size: var(--lx-font-size-sm, 11px);
  font-weight: 600;
  color: var(--file-muted, var(--lx-text-muted));
}

.wf-summary-tools {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.wf-mode-toggle {
  display: inline-flex;
  padding: 2px;
  border: 1px solid var(--file-line, var(--lx-border-subtle));
  border-radius: 6px;
}

.wf-mode-btn {
  padding: 2px 8px;
  border: 0;
  border-radius: 4px;
  background: transparent;
  color: var(--file-muted, var(--lx-text-muted));
  font-size: var(--lx-font-size-sm, 11px);
  cursor: pointer;
}

.wf-mode-btn[aria-pressed='true'] {
  background: var(--file-tab, var(--lx-surface-sunken));
  color: var(--file-ink, var(--lx-text-primary));
  font-weight: 600;
}

.wf-copy-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 24px;
  height: 24px;
  padding: 0;
  border: 1px solid var(--file-line, var(--lx-border-subtle));
  border-radius: 6px;
  background: transparent;
  color: var(--file-muted, var(--lx-text-muted));
  cursor: pointer;
}

.wf-copy-btn:hover {
  background: var(--file-tab, var(--lx-surface-sunken));
  color: var(--file-ink, var(--lx-text-primary));
}

.wf-summary-markdown {
  padding: 12px;
  border: 1px solid var(--file-line, var(--lx-border-subtle));
  border-radius: 8px;
  background: var(--file-bg, var(--lx-surface));
  font-size: var(--lx-font-size-md, 12px);
}

.wf-summary-raw {
  margin: 0;
  padding: 10px 12px;
  border: 1px solid var(--file-line, var(--lx-border-subtle));
  border-radius: 6px;
  background: var(--file-tab, var(--lx-surface-sunken));
  font-family: var(--font-lx-code, ui-monospace, SFMono-Regular, Menlo, monospace);
  font-size: var(--lx-font-size-sm, 11px);
  line-height: 1.5;
  color: var(--file-ink-hover, var(--lx-text-secondary));
  white-space: pre-wrap;
  word-break: break-word;
}

.wf-summary-empty {
  margin: 0;
  font-size: var(--lx-font-size-md, 12px);
  color: var(--file-muted, var(--lx-text-muted));
}

.wf-summary-task-details {
  border-top: 1px solid var(--file-line, var(--lx-border-subtle));
  padding-top: 12px;
}

.wf-summary-task-toggle {
  cursor: pointer;
  user-select: none;
  font-size: var(--lx-font-size-sm, 11px);
  font-weight: 600;
  color: var(--file-muted, var(--lx-text-muted));
  margin-bottom: 8px;
}

.wf-inspector-empty-wrap {
  display: flex;
  flex-direction: column;
  height: 100%;
}

.wf-inspector-empty-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 10px 12px 10px 16px;
  border-bottom: 1px solid var(--file-line, var(--lx-border-subtle));
}

.wf-inspector-empty-label {
  font-size: var(--lx-font-size-lg, 13px);
  font-weight: 600;
  color: var(--file-ink, var(--lx-text-primary));
}

.wf-inspector-empty {
  margin: 0;
  padding: 24px 16px;
  font-size: var(--lx-font-size-md, 12px);
  color: var(--file-muted, var(--lx-text-muted));
}

@media (prefers-reduced-motion: reduce) {
  .wf-telemetry-dot,
  .wf-tab-judging-dot,
  .wf-icon-btn,
  .wf-tab {
    animation: none;
    transition: none;
  }
}
</style>
