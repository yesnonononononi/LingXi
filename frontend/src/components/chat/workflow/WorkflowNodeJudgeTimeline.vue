<script setup lang="ts">
/**
 * 只读审查时间线：以连续 1px 发丝线竖轴 + 6px 语义圆点呈现每次审查轮次、耗时与判定理由。
 *
 * <p>遵循无 AI 味工艺约定：不使用圆角彩色粗左边框卡片，数字统一 {@code tabular-nums}。</p>
 */
import type {WorkflowNodeJudgeRecord} from '../../../types/workflowEvent';
import {t} from '../../../i18n';
import {formatWorkflowDuration} from './workflowFormat';

defineProps<{
  records: WorkflowNodeJudgeRecord[];
  hasFailBranch: boolean;
}>();

const outcomeLabel = (record: WorkflowNodeJudgeRecord): string => {
  if (record.state === 'JUDGING') return t('filePreview.workflowJudgeOutcomeRunning');
  if (record.outcome === 'PASSED') return t('filePreview.workflowJudgeOutcomePassed');
  if (record.outcome === 'FAILED') return t('filePreview.workflowJudgeOutcomeFailed');
  return t('filePreview.workflowJudgeOutcomeFault');
};

const outcomeClass = (record: WorkflowNodeJudgeRecord): string => {
  if (record.state === 'JUDGING') return 'is-judging';
  if (record.outcome === 'PASSED') return 'is-passed';
  if (record.outcome === 'FAILED') return 'is-failed';
  return 'is-fault';
};
</script>

<template>
  <div class="wf-judge-wrap">
    <p v-if="records.length === 0" class="wf-judge-empty">
      {{
        hasFailBranch
          ? t('filePreview.workflowJudgeEmptyWithFail')
          : t('filePreview.workflowJudgeEmptyNoFail')
      }}
    </p>

    <ol v-else class="wf-judge-timeline">
      <li
        v-for="item in records"
        :key="`${item.execCount}-${item.attempt}`"
        class="wf-judge-step"
        :class="outcomeClass(item)"
      >
        <span class="wf-judge-rail" aria-hidden="true">
          <span class="wf-judge-dot" />
        </span>
        <div class="wf-judge-content">
          <div class="wf-judge-head">
            <span class="wf-judge-attempt">
              {{ t('filePreview.workflowJudgeAttemptLabel', {exec: item.execCount, attempt: item.attempt}) }}
            </span>
            <span class="wf-judge-meta">
              <span v-if="item.durationMs !== null" class="wf-judge-duration">
                {{ formatWorkflowDuration(item.durationMs) }}
              </span>
              <span class="wf-judge-outcome" :class="outcomeClass(item)">
                {{ outcomeLabel(item) }}
              </span>
            </span>
          </div>
          <p v-if="item.reason" class="wf-judge-reason">{{ item.reason }}</p>
        </div>
      </li>
    </ol>
  </div>
</template>

<style scoped>
.wf-judge-wrap {
  flex: 1 1 0%;
  min-width: 0;
  min-height: 0;
  padding: 16px;
  overflow: auto;
}

.wf-judge-empty {
  margin: 0;
  padding: 8px 0;
  font-size: var(--lx-font-size-md, 12px);
  line-height: 1.6;
  color: var(--file-muted, var(--lx-text-muted));
  text-wrap: pretty;
}

.wf-judge-timeline {
  display: flex;
  flex-direction: column;
  margin: 0;
  padding: 0;
  list-style: none;
}

.wf-judge-step {
  position: relative;
  display: grid;
  grid-template-columns: 14px minmax(0, 1fr);
  gap: 10px;
  padding-bottom: 16px;
}

.wf-judge-step:last-child {
  padding-bottom: 0;
}

.wf-judge-rail {
  position: relative;
  display: flex;
  justify-content: center;
  padding-top: 5px;
}

.wf-judge-step:not(:last-child) .wf-judge-rail::after {
  content: '';
  position: absolute;
  top: 13px;
  bottom: -5px;
  left: 50%;
  width: 1px;
  transform: translateX(-50%);
  background: var(--file-line, var(--lx-border-subtle));
}

.wf-judge-dot {
  width: 6px;
  height: 6px;
  border-radius: 9999px;
  background: var(--file-muted, var(--lx-text-muted));
}

.wf-judge-step.is-passed .wf-judge-dot {
  background: var(--lx-success);
}

.wf-judge-step.is-failed .wf-judge-dot {
  background: var(--lx-danger);
}

.wf-judge-step.is-judging .wf-judge-dot,
.wf-judge-step.is-fault .wf-judge-dot {
  background: var(--lx-warning);
}

.wf-judge-step.is-judging .wf-judge-dot {
  animation: wf-judge-pulse 1.1s ease-in-out infinite;
}

@keyframes wf-judge-pulse {
  0%,
  100% {
    opacity: 0.4;
  }
  50% {
    opacity: 1;
  }
}

.wf-judge-content {
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
  padding-bottom: 12px;
  border-bottom: 1px solid var(--file-line, var(--lx-border-subtle));
}

.wf-judge-step:last-child .wf-judge-content {
  padding-bottom: 0;
  border-bottom: 0;
}

.wf-judge-head {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  justify-content: space-between;
  gap: 4px 12px;
}

.wf-judge-attempt {
  font-family: var(--font-lx-code, ui-monospace, SFMono-Regular, Menlo, monospace);
  font-size: var(--lx-font-size-sm, 11px);
  font-variant-numeric: tabular-nums;
  color: var(--file-muted, var(--lx-text-muted));
}

.wf-judge-meta {
  display: inline-flex;
  align-items: baseline;
  gap: 8px;
}

.wf-judge-duration {
  font-family: var(--font-lx-code, ui-monospace, SFMono-Regular, Menlo, monospace);
  font-size: var(--lx-font-size-sm, 11px);
  font-variant-numeric: tabular-nums;
  color: var(--file-muted, var(--lx-text-muted));
}

.wf-judge-outcome {
  font-size: var(--lx-font-size-sm, 11px);
  font-weight: 600;
}

.wf-judge-outcome.is-passed {
  color: var(--lx-success);
}

.wf-judge-outcome.is-failed {
  color: var(--lx-danger);
}

.wf-judge-outcome.is-judging,
.wf-judge-outcome.is-fault {
  color: var(--lx-warning);
}

.wf-judge-reason {
  margin: 0;
  padding: 8px 10px;
  border: 1px solid var(--file-line, var(--lx-border-subtle));
  border-radius: 6px;
  background: var(--file-tab, var(--lx-surface-sunken));
  font-size: var(--lx-font-size-md, 12px);
  line-height: 1.5;
  color: var(--file-ink-hover, var(--lx-text-secondary));
  white-space: pre-wrap;
  word-break: break-word;
  text-wrap: pretty;
}

@media (prefers-reduced-motion: reduce) {
  .wf-judge-step.is-judging .wf-judge-dot {
    animation: none;
  }
}
</style>
