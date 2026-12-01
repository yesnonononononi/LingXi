<script setup lang="ts">
/**
 * 执行清单结果渲染器。
 *
 * <p>六件套只有两种回执形状（实测见 `.lingxi/design/tool-result-inventory.md`）：</p>
 * <ul>
 *   <li><b>写回执</b>（create / modify / delete / update）：`stepCount` 是判别键，
 *       带 `progressVersion` / `openStepCount` / `hint`，`update` 还可能带命中的 `step` 与 `nextStep`；</li>
 *   <li><b>快照</b>（get_current_checklist / get_checklist）：`checklist` 键存在即此分支，
 *       值为 `ChecklistVO | null`，null 时只有 `hint`。</li>
 * </ul>
 *
 * <p>清单级状态（ACTIVE/COMPLETED/FAILED/CLOSED/UNFINISHED/DELETED）与步骤级状态
 * （PENDING/IN_PROGRESS/…）是两套词表，这里各用一套文案，不混。</p>
 */
import {computed} from 'vue';
import type {ToolResultRenderContext} from './toolResultRenderers';
import {resolveChecklistShape} from '../../../../utils/toolResultShapes';
import {fieldArray, fieldInt, fieldObject, fieldText} from '../../../../utils/toolResultFields';
import {t} from '../../../../i18n';
import TextResult from './TextResult.vue';

const props = defineProps<ToolResultRenderContext>();

/** 分支判别交给判别层，组件只负责画。 */
const shape = computed(() => resolveChecklistShape(props.payload.json));

/** 已处理（终态）的步骤状态，与清单面板同一口径。 */
const SETTLED = new Set(['COMPLETED', 'FAILED', 'SKIPPED']);

/** 清单级状态：只有终态与异常态需要文案，ACTIVE 就是默认进行中。 */
function checklistStatusLabel(status: string | null): string | null {
  switch (status) {
    case 'COMPLETED': return t('chat.checklist.status.COMPLETED');
    case 'FAILED': return t('chat.checklist.failedResult');
    case 'CLOSED': return t('chat.checklist.closedResult');
    case 'DELETED': return t('chat.checklist.deletedResult');
    case 'UNFINISHED': return t('chat.checklist.unfinished');
    default: return null;
  }
}

/** 步骤状态：五态齐全，超出词表就原样显示。 */
function stepStatusLabel(status: string | null): string {
  if (!status) return '';
  const known = ['PENDING', 'IN_PROGRESS', 'COMPLETED', 'FAILED', 'SKIPPED'];
  return known.includes(status) ? t(`chat.checklist.status.${status}`) : status;
}

/** 写回执：`stepCount` 是判别键。 */
const receipt = computed(() => {
  if (shape.value !== 'receipt') return null;
  const json = props.payload.json;
  const stepCount = fieldInt(json, 'stepCount');
  if (stepCount == null) return null;
  const open = fieldInt(json, 'openStepCount');
  return {
    status: checklistStatusLabel(fieldText(json, 'status')),
    settled: open == null ? null : stepCount - open,
    total: stepCount,
    open,
    hint: fieldText(json, 'hint'),
    step: stepLine(fieldObject(json, 'step')),
    nextStep: stepLine(fieldObject(json, 'nextStep')),
  };
});

/** 回执里的单个步骤只带 `{stepId, seq, status}`，画「第 N 步 · 状态」。 */
function stepLine(step: Record<string, unknown> | null): {seq: number; status: string} | null {
  const seq = fieldInt(step, 'seq');
  return seq == null ? null : {seq, status: stepStatusLabel(fieldText(step, 'status'))};
}

/** 快照：`checklist` 键存在即此分支（值可以为 null）。 */
const snapshot = computed(() => {
  if (shape.value !== 'snapshot') return null;
  const json = props.payload.json;
  const checklist = fieldObject(json, 'checklist');
  const steps = fieldArray(checklist, 'steps')
    .map(item => (item && typeof item === 'object' ? (item as Record<string, unknown>) : null))
    .map(item => ({
      seq: fieldInt(item, 'seq') ?? 0,
      content: fieldText(item, 'content') ?? '',
      status: fieldText(item, 'status'),
    }))
    .sort((left, right) => left.seq - right.seq);
  return {
    title: fieldText(checklist, 'title'),
    status: checklistStatusLabel(fieldText(checklist, 'status')),
    hint: fieldText(json, 'hint'),
    steps,
    settled: steps.filter(step => step.status && SETTLED.has(step.status)).length,
  };
});
</script>

<template>
  <div class="font-mono text-lx-fs-md leading-relaxed select-text">
    <!-- 写回执 -->
    <template v-if="receipt">
      <div class="flex flex-wrap items-center gap-x-2 gap-y-1">
        <span v-if="receipt.settled != null && receipt.open != null" :class="props.isDark ? 'text-lx-secondary' : 'text-lx-primary-soft'">
          {{ t('chat.message.checklistSummary', {settled: receipt.settled, total: receipt.total, open: receipt.open}) }}
        </span>
        <span v-else class="text-lx-muted">{{ receipt.total }}</span>
        <span v-if="receipt.status" class="rounded px-1.5 py-0.5 text-xs text-lx-muted bg-lx-surface-sunken">{{ receipt.status }}</span>
      </div>
      <div v-if="receipt.step" class="mt-1 text-xs text-lx-muted">
        {{ t('chat.message.checklistStepSeq', {seq: receipt.step.seq}) }} · {{ receipt.step.status }}
      </div>
      <div v-if="receipt.nextStep" class="mt-0.5 text-xs text-lx-muted">
        → {{ t('chat.message.checklistStepSeq', {seq: receipt.nextStep.seq}) }} · {{ receipt.nextStep.status }}
      </div>
      <div v-if="receipt.hint" class="mt-1 text-xs text-lx-muted break-all">{{ receipt.hint }}</div>
    </template>

    <!-- 快照 -->
    <template v-else-if="snapshot">
      <div v-if="snapshot.title || snapshot.status" class="flex flex-wrap items-center gap-x-2 gap-y-1">
        <span :class="props.isDark ? 'text-lx-secondary' : 'text-lx-primary-soft'" class="break-all">{{ snapshot.title }}</span>
        <span v-if="snapshot.status" class="rounded px-1.5 py-0.5 text-xs text-lx-muted bg-lx-surface-sunken">{{ snapshot.status }}</span>
        <span v-if="snapshot.steps.length" class="text-xs text-lx-muted">{{ snapshot.settled }}/{{ snapshot.steps.length }}</span>
      </div>
      <ul v-if="snapshot.steps.length" class="mt-1.5 max-h-[220px] space-y-0.5 overflow-y-auto scrollbar-thin">
        <li v-for="step in snapshot.steps" :key="step.seq" class="flex min-w-0 items-start gap-2 text-xs">
          <span class="shrink-0 select-none text-lx-muted">{{ step.seq }}.</span>
          <span class="min-w-0 flex-1 break-all" :class="props.isDark ? 'text-lx-secondary' : 'text-lx-primary-soft'">{{ step.content }}</span>
          <span class="shrink-0 text-lx-muted">{{ stepStatusLabel(step.status) }}</span>
        </li>
      </ul>
      <div v-if="snapshot.hint" class="mt-1 text-xs text-lx-muted break-all">{{ snapshot.hint }}</div>
    </template>

    <TextResult v-else v-bind="props" />
  </div>
</template>
