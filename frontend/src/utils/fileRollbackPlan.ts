/**
 * 回滚清单的纯投影：后端计划 → 每行能不能勾、为什么不能。
 *
 * <p>为什么单独成模块：门禁结论只认后端（RESTORE / DELETE 可动盘，SKIP 带原因），
 * 「哪些行可勾」「默认勾哪些」属于摆放判断，写进 `.vue` 就只能靠点界面验。
 * 这里不重算任何一条门禁，只做映射。</p>
 */
import type {FileRollbackPlan} from '../services/fileRollback';

/** 卡片一行在回滚模式下的门禁结论。 */
export interface RollbackRowState {
  filePath: string;
  /** 会动盘（RESTORE / DELETE）。 */
  actionable: boolean;
  /** 不可执行的原因：后端原文；`null` 表示计划里没有这一行，也说不出原因。 */
  reason: string | null;
}

/**
 * 按卡片行顺序给出门禁结论。
 *
 * <p><b>只输出卡片上的行</b>：计划是整执行口径，可能含别的轮次改过的文件；那些文件不属于这张卡片，
 * 一个都不许出现在勾选列表里 —— 否则用户以为在撤本轮，实际撤了别的轮次。</p>
 *
 * <p>计划里缺这一行时不猜：`actionable=false` + `reason=null`，界面给「计划里没有这个文件」。</p>
 */
export function resolveRollbackRows(plan: FileRollbackPlan | null | undefined,
                                    filePaths: string[]): RollbackRowState[] {
  const byPath = new Map<string, RollbackRowState>();
  for (const item of plan?.items ?? []) {
    if (byPath.has(item.filePath)) continue;
    byPath.set(item.filePath, {
      filePath: item.filePath,
      actionable: item.action !== 'SKIP',
      reason: item.action === 'SKIP' ? (item.reason ?? null) : null
    });
  }
  return filePaths.map(filePath => byPath.get(filePath)
    ?? {filePath, actionable: false, reason: null});
}

/** 默认勾选：可执行的全选，不可执行的一条都不选（跳过是结论，不是选项）。 */
export function defaultRollbackSelection(rows: RollbackRowState[]): string[] {
  return rows.filter(row => row.actionable).map(row => row.filePath);
}

/** 提交前再收敛一次：勾中的里只要可执行的，防止把跳过项当承诺发出去。 */
export function submittedRollbackPaths(rows: RollbackRowState[], selected: string[]): string[] {
  const actionable = new Set(rows.filter(row => row.actionable).map(row => row.filePath));
  return selected.filter(filePath => actionable.has(filePath));
}

/**
 * 拿「本轮改动」各行共同的执行标识。
 *
 * <p>卡片是按轮次渲染的，而回滚按执行生效；只有当这一轮的所有行都属于同一个执行时才给入口。
 * 出现多个执行标识说明数据本身异常，此时**不猜**：宁可不给按钮，也不要回滚到别人的执行上。</p>
 */
export function resolveRollbackExecutionId(executionIds: Array<string | undefined | null>): string | null {
  const distinct = new Set<string>();
  for (const id of executionIds) {
    if (id === undefined || id === null || id === '') continue;
    distinct.add(String(id));
  }
  return distinct.size === 1 ? [...distinct][0] : null;
}
