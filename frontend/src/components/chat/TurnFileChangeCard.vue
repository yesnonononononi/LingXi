<template>
  <div
    v-if="rows.length"
    data-testid="turn-file-changes"
    data-slot="turn-file-change-card"
    class="w-full rounded-2xl border border-lx-border-subtle bg-lx-surface px-3 py-2.5 my-1.5 transition-colors"
  >
    <div class="flex items-center justify-between gap-3">
      <div class="flex items-center gap-2 min-w-0">
        <span :class="['text-lx-fs-md font-medium', isDark ? 'text-lx-secondary' : 'text-lx-secondary']">
          {{ t('turnFileChanges.title') }}
        </span>
        <span :class="['text-lx-fs-xs', isDark ? 'text-lx-muted' : 'text-lx-faint']">
          {{ t('turnFileChanges.fileCount', {count: String(rows.length)}) }}
        </span>
        <span class="inline-flex items-center gap-1 font-mono text-lx-fs-md font-medium leading-none select-none">
          <span class="text-lx-diff-add-ink">+{{ totals.plusLines }}</span>
          <span class="text-lx-diff-del-ink">-{{ totals.minusLines }}</span>
        </span>
      </div>
      <span v-if="rollbackPhase === 'loading'" data-testid="turn-file-changes-rollback-loading"
            :class="['shrink-0 text-lx-fs-xs', isDark ? 'text-lx-muted' : 'text-lx-faint']">
        {{ t('turnFileChanges.rollbackLoading') }}
      </span>
      <span v-else class="flex shrink-0 items-center gap-1">
        <button
          v-if="reviewAnchor"
          type="button"
          data-testid="turn-file-changes-review"
          :class="['rounded-lg px-2 py-1 text-lx-fs-xs',
                   isDark ? 'text-lx-tertiary hover:bg-lx-surface-hover' : 'text-lx-tertiary hover:bg-lx-surface-hover']"
          @click="openReview"
        >{{ t('turnFileChanges.reviewAction') }}</button>
        <button
          v-if="rollbackExecutionId && rollbackPhase === 'idle'"
          type="button"
          data-testid="turn-file-changes-rollback"
          :class="['rounded-lg px-2 py-1 text-lx-fs-xs',
                   isDark ? 'text-lx-tertiary hover:bg-lx-surface-hover' : 'text-lx-tertiary hover:bg-lx-surface-hover']"
          @click="beginRollback"
        >{{ t('turnFileChanges.rollbackAction') }}</button>
      </span>
    </div>

    <p v-if="rollbackSelecting" data-testid="turn-file-changes-rollback-hint"
       :class="['mt-1 text-lx-fs-xs leading-relaxed', isDark ? 'text-lx-muted' : 'text-lx-faint']">
      {{ t('turnFileChanges.rollbackSelectHint') }}
    </p>
    <p v-if="rollbackSelecting" data-testid="turn-file-changes-rollback-scope"
       :class="['text-lx-fs-xs leading-relaxed', isDark ? 'text-lx-muted' : 'text-lx-faint']">
      {{ t('turnFileChanges.rollbackScopeHint') }}
    </p>
    <p v-if="rollbackError" data-testid="turn-file-changes-rollback-error"
       class="mt-1 text-lx-fs-xs text-lx-diff-del-ink">{{ rollbackError }}</p>

    <div class="mt-2 flex flex-col gap-0.5 max-h-[16rem] overflow-y-auto">
      <component
        :is="rollbackSelecting ? 'label' : (row.edit ? 'button' : 'div')"
        v-for="row in rows"
        :key="row.filePath"
        :type="!rollbackSelecting && row.edit ? 'button' : undefined"
        :class="['flex w-full items-center gap-2 rounded-lg px-1.5 py-1 text-left',
                 !rollbackSelecting && row.edit ? (isDark ? 'cursor-pointer hover:bg-lx-surface-hover' : 'cursor-pointer hover:bg-lx-surface-hover') : '',
                 rollbackSelecting ? (gate(row).actionable ? 'cursor-pointer hover:bg-lx-surface-hover' : 'cursor-not-allowed opacity-70') : '']"
        data-testid="turn-file-changes-row"
        @click="openDiff(row)"
      >
        <input
          v-if="rollbackSelecting"
          type="checkbox"
          data-testid="turn-file-change-check"
          :checked="rollback.isSelected(row.filePath)"
          :disabled="!gate(row).actionable"
          @change="rollback.toggle(row.filePath)"
        />
        <span :class="['truncate text-lx-fs-sm', isDark ? 'text-lx-secondary' : 'text-lx-secondary']">
          {{ row.name }}
        </span>
        <span v-if="row.dir" :class="['truncate text-lx-fs-xs', isDark ? 'text-lx-faint' : 'text-lx-muted']">
          {{ row.dir }}
        </span>
        <span v-if="row.created" :class="chipClass('ok')">{{ t('turnFileChanges.created') }}</span>
        <span v-if="row.rolledBack" data-testid="turn-file-changes-rolled-back" :class="chipClass('muted')">
          {{ t('turnFileChanges.rolledBack') }}
        </span>
        <span v-if="row.edits > 1" :class="chipClass('muted')">
          {{ t('turnFileChanges.edits', {count: String(row.edits)}) }}
        </span>
        <span
          v-if="rollbackSelecting && !gate(row).actionable"
          data-testid="turn-file-change-skip-reason"
          :class="['shrink-0 text-lx-fs-xs', isDark ? 'text-lx-muted' : 'text-lx-faint']"
        >{{ skipReason(row) }}</span>
        <span v-else class="ml-auto inline-flex shrink-0 items-center gap-1 font-mono text-lx-fs-sm leading-none select-none">
          <span class="text-lx-diff-add-ink">+{{ row.plusLines }}</span>
          <span class="text-lx-diff-del-ink">-{{ row.minusLines }}</span>
        </span>
      </component>
    </div>

    <div v-if="rollbackSelecting" data-testid="turn-file-changes-rollback-actions"
         class="mt-2 flex items-center justify-end gap-2">
      <span :class="['mr-auto text-lx-fs-xs', isDark ? 'text-lx-muted' : 'text-lx-faint']">
        {{ rollbackCanConfirm || rollbackSelection.length
          ? t('turnFileChanges.rollbackSelected', {count: String(rollbackSelection.length)})
          : t('turnFileChanges.rollbackNothing') }}
      </span>
      <button type="button" data-testid="file-rollback-cancel"
              :class="['rounded-lg px-3 py-1.5 text-lx-fs-sm',
                       isDark ? 'text-lx-tertiary hover:bg-lx-surface-hover' : 'text-lx-tertiary hover:bg-lx-surface-hover']"
              @click="rollback.reset()">{{ t('turnFileChanges.rollbackCancel') }}</button>
      <button
        type="button"
        data-testid="file-rollback-confirm"
        :disabled="!rollbackCanConfirm"
        :class="['rounded-lg px-3 py-1.5 text-lx-fs-sm font-medium',
                 rollbackCanConfirm
                   ? (isDark ? 'bg-lx-danger/20 text-lx-danger hover:bg-lx-danger/30' : 'bg-lx-diff-del-ink/10 text-lx-diff-del-ink hover:bg-lx-diff-del-ink/20')
                   : (isDark ? 'bg-lx-surface-hover text-lx-muted' : 'bg-lx-surface-hover text-lx-faint')]"
        @click="confirmRollback"
      >{{ rollbackPhase === 'running' ? t('turnFileChanges.rollbackRunning') : t('turnFileChanges.rollbackConfirm') }}</button>
    </div>

    <div v-if="rollbackPhase === 'done'" data-testid="file-rollback-result"
         :class="['mt-2 rounded-lg px-2 py-2 text-lx-fs-sm',
                  isDark ? 'bg-lx-surface-hover text-lx-secondary' : 'bg-lx-surface-hover text-lx-secondary']">
      <div>{{ t('turnFileChanges.rollbackDone', {count: String(rollbackSuccessCount)}) }}</div>
      <div v-if="rollbackFailureCount" class="mt-1 text-lx-diff-del-ink">
        {{ t('turnFileChanges.rollbackFailed', {count: String(rollbackFailureCount)}) }}
      </div>
      <div :class="['mt-1 text-lx-fs-xs', isDark ? 'text-lx-muted' : 'text-lx-faint']">
        {{ t('turnFileChanges.rollbackBackupHint') }}
      </div>
      <button type="button" data-testid="file-rollback-finish"
              :class="['mt-2 rounded-lg px-2 py-1 text-lx-fs-xs',
                       isDark ? 'text-lx-tertiary hover:bg-lx-surface-hover' : 'text-lx-tertiary hover:bg-lx-surface-hover']"
              @click="rollback.reset()">{{ t('turnFileChanges.rollbackFinish') }}</button>
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * 轮次末尾的「本轮改动」清单：同一文件合并成一行显示净改动。
 *
 * <p>数字来自后端重算（差异依次重放回基线再整体做差异）：每次编辑的 +N/−M 是独立统计，
 * 同一行改两次会记两次；前端因此不做任何累加。</p>
 *
 * <p><b>纯展示，不发请求</b>：清单随轮次视图（{@code TurnViewVO.fileChanges}）同帧到达。
 * 曾经这里在挂载后自己请求 {@code /a/file-edits/turns/{turnId}/summary}，于是加载会话时
 * 先按「无卡片」排版、滚到底，卡片数据回来后再长出一块高度，视图被强行顶走一段。
 * 数据与消息同帧进来，就没有这次高度突变 —— 也不要为了「复用」再把这层请求加回来。
 * 唯一的请求是用户点「回滚」后拉预览计划，那是显式动作。</p>
 *
 * <p><b>回滚就地在清单上勾选</b>：入口只在执行标识唯一时出现（清单按轮次渲染、回滚按执行生效，
 * 两个执行混在一张卡上说明数据异常，此时宁可不给按钮）；点开后行左侧出勾选框，可执行的默认勾上，
 * 不可回滚的行置灰并显示后端给的原因 —— 勾选范围只限这张卡的行，计划的其它文件不会偷偷参与。
 * 回滚成功后清单靠后端重推的轮次视图刷新，卡片自己不发请求、也不伪造「已回滚」状态。</p>
 */
import {computed, inject} from 'vue';
import {t} from '../../i18n';
import {FILE_PREVIEW_KEY} from '../../types/filePreview';
import type {TurnFileChangeVO} from '../../types/block';
import {useFileRollback} from '../../composables/useFileRollback';
import {
  buildTurnFileChangeRows,
  toReviewFiles,
  turnFileChangeTotals,
  type TurnFileChangeRow
} from '../../utils/turnFileChanges';
import {resolveRollbackExecutionId, type RollbackRowState} from '../../utils/fileRollbackPlan';

const props = defineProps<{
  /** 本轮改动清单（来自轮次视图）；空数组即整卡不渲染。 */
  items?: TurnFileChangeVO[] | null;
  sessionId?: string | number;
  isDark?: boolean;
}>();

const openFilePreview = inject(FILE_PREVIEW_KEY, null);

const rollback = useFileRollback();
const {
  phase: rollbackPhase,
  selected: rollbackSelection,
  result: rollbackResult,
  error: rollbackError,
  selecting: rollbackSelecting,
  canConfirm: rollbackCanConfirm
} = rollback;

const rows = computed<TurnFileChangeRow[]>(() => buildTurnFileChangeRows(props.items));
const totals = computed(() => turnFileChangeTotals(rows.value));
/** 同轮可切换的文件清单：点开任意一行后，预览面板右侧据此列出本轮其余改动。 */
const reviewFiles = computed(() => toReviewFiles(rows.value));
/** 回滚按执行生效：只有整张卡的所有行同属一个执行时才给入口（多于一个说明数据异常）。 */
const rollbackExecutionId = computed(() =>
  resolveRollbackExecutionId((props.items ?? []).map(item => item.executionId)));
const rollbackSuccessCount = computed(() =>
  rollbackResult.value?.outcomes.filter(outcome => outcome.success).length ?? 0);
const rollbackFailureCount = computed(() =>
  (rollbackResult.value?.outcomes.length ?? 0) - rollbackSuccessCount.value);

/** 行门禁：只问 composable 拿结论，前端不自己判「这条能不能撤」。 */
const gate = (row: TurnFileChangeRow): RollbackRowState => rollback.gate(row.filePath);
/** 计划里没有这一行时后端说不出原因，这里只补一句「没结论」，不编造门禁。 */
const skipReason = (row: TurnFileChangeRow): string =>
  gate(row).reason ?? t('turnFileChanges.rollbackNoConclusion');

const beginRollback = async (): Promise<void> => {
  const executionId = rollbackExecutionId.value;
  if (!executionId) return;
  await rollback.begin(executionId, rows.value.map(row => row.filePath));
};

const confirmRollback = async (): Promise<void> => {
  const executionId = rollbackExecutionId.value;
  if (!executionId) return;
  await rollback.confirm(executionId);
};

/** 审查入口的锚点行：本轮清单里第一个带差异正文的行。 */
const reviewAnchor = computed<TurnFileChangeRow | null>(() => rows.value.find(row => row.edit) ?? null);

/** 点行打开差异；历史轮次没有差异正文、或正处在勾选态时，行本身不可点开。 */
const openDiff = (row: TurnFileChangeRow): void => {
  if (rollbackSelecting.value || !row.edit) return;
  // 连同本轮清单一起带过去：面板右侧据此列出其余改动文件，点行即可在本轮内左右切换。
  openFilePreview?.({
    sessionId: props.sessionId,
    path: row.filePath,
    edit: row.edit,
    review: {files: reviewFiles.value}
  });
};

/** 「审查」直接打开右侧预览面板看整轮差异：等同点首个可看的行，不另造取数链路。 */
const openReview = (): void => {
  const anchor = reviewAnchor.value;
  if (anchor) openDiff(anchor);
};

/** 行内小标签配色：只区分「新建」和「多次修改」两种语义，不承载交互。 */
const chipClass = (tone: 'ok' | 'muted'): string => {
  const base = 'shrink-0 rounded px-1 py-0.5 text-lx-fs-xs leading-none';
  if (tone === 'ok') {
    return `${base} ${props.isDark ? 'bg-lx-success/15 text-lx-success' : 'bg-lx-success/10 text-lx-diff-add-ink'}`;
  }
  return `${base} ${props.isDark ? 'bg-lx-surface-hover text-lx-tertiary' : 'bg-lx-surface-hover text-lx-muted'}`;
};
</script>
