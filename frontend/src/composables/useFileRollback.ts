/**
 * 「本轮改动」清单的回滚交互状态机：空闲 → 读计划 → 勾选 → 提交 → 轻提示后归位。
 *
 * <p><b>两段式是契约</b>：必须先把计划拉回来（`preview` 只读），用户看到哪些能撤、哪些为什么不能，
 * 才允许提交。所以进入勾选态的入口只有一个 `begin`，它不发写盘请求。</p>
 *
 * <p><b>结果只认后端回执</b>：不做乐观渲染，写成功与否逐文件看 `outcomes`，通过全局 toast 反馈后直接回到空闲态，
 * 不在卡片内残留结果确认框；清单里「已回滚」标记由后端重推轮次视图刷新，这里不自己改。</p>
 */
import {computed, type ComputedRef, ref, type Ref} from 'vue';
import {t} from '../i18n';
import {isOk} from '../utils/api';
import {FileRollbackAPI} from '../services/fileRollback';
import {toast} from './useToast';
import {
    defaultRollbackSelection,
    resolveRollbackRows,
    type RollbackRowState,
    submittedRollbackPaths
} from '../utils/fileRollbackPlan';

export type RollbackPhase = 'idle' | 'loading' | 'selecting' | 'running';

/** 一段风险动作的可见状态：`selecting`/`running` 时清单要切换成勾选形态。 */
export interface FileRollback {
  phase: Ref<RollbackPhase>;
  rows: Ref<RollbackRowState[]>;
  selected: Ref<string[]>;
  selecting: ComputedRef<boolean>;
  canConfirm: ComputedRef<boolean>;
  begin: (executionId: string, filePaths: string[]) => Promise<void>;
  toggle: (filePath: string) => void;
  confirm: (executionId: string) => Promise<void>;
  reset: () => void;
  gate: (filePath: string) => RollbackRowState;
  isSelected: (filePath: string) => boolean;
}

/** 请求层失败翻成人话：后端业务拒绝走 `Result.errMsg`，网络/协议异常走 `Error.message`。 */
function describeFailure(failure: unknown): string {
  return failure instanceof Error && failure.message
    ? failure.message
    : t('turnFileChanges.rollbackRequestFailed');
}

export function useFileRollback(): FileRollback {
  const phase = ref<RollbackPhase>('idle');
  const rows = ref<RollbackRowState[]>([]);
  const selected = ref<string[]>([]);

  const selecting = computed(() => phase.value === 'selecting' || phase.value === 'running');
  const canConfirm = computed(() => phase.value === 'selecting' && selected.value.length > 0);

  const gate = (filePath: string): RollbackRowState =>
    rows.value.find(row => row.filePath === filePath)
      ?? {filePath, actionable: false, reason: null};

  const isSelected = (filePath: string): boolean => selected.value.includes(filePath);

  const reset = (): void => {
    phase.value = 'idle';
    rows.value = [];
    selected.value = [];
  };

  const begin = async (executionId: string, filePaths: string[]): Promise<void> => {
    phase.value = 'loading';
    selected.value = [];
    try {
      const response = await FileRollbackAPI.preview(executionId);
      if (!isOk(response?.code) || !response.data) {
        toast(response?.errMsg || t('turnFileChanges.rollbackPreviewFailed'), 'danger');
        phase.value = 'idle';
        return;
      }
      rows.value = resolveRollbackRows(response.data, filePaths);
      selected.value = defaultRollbackSelection(rows.value);
      phase.value = 'selecting';
    } catch (failure) {
      toast(describeFailure(failure), 'danger');
      phase.value = 'idle';
    }
  };

  const toggle = (filePath: string): void => {
    if (!gate(filePath).actionable) return;
    selected.value = isSelected(filePath)
      ? selected.value.filter(path => path !== filePath)
      : [...selected.value, filePath];
  };

  const confirm = async (executionId: string): Promise<void> => {
    const paths = submittedRollbackPaths(rows.value, selected.value);
    if (phase.value !== 'selecting' || paths.length === 0) return;
    phase.value = 'running';
    try {
      const response = await FileRollbackAPI.rollback(executionId, paths);
      if (!isOk(response?.code) || !response.data) {
        toast(response?.errMsg || t('turnFileChanges.rollbackRequestFailed'), 'danger');
        phase.value = 'selecting';
        return;
      }
      const outcomes = response.data.outcomes ?? [];
      const successCount = outcomes.filter(outcome => outcome.success).length;
      const failureCount = outcomes.length - successCount;
      if (failureCount > 0) {
        const summary = successCount > 0
          ? `${t('turnFileChanges.rollbackDone', {count: String(successCount)})} · ${t('turnFileChanges.rollbackFailed', {count: String(failureCount)})}`
          : t('turnFileChanges.rollbackFailed', {count: String(failureCount)});
        toast(summary, 'danger');
      } else {
        toast(t('turnFileChanges.rollbackDone', {count: String(successCount)}), 'success');
      }
      reset();
    } catch (failure) {
      toast(describeFailure(failure), 'danger');
      phase.value = 'selecting';
    }
  };

  return {phase, rows, selected, selecting, canConfirm,
    begin, toggle, confirm, reset, gate, isSelected};
}
