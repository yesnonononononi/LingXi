import assert from 'node:assert/strict';
import test from 'node:test';
import {
    defaultRollbackSelection,
    resolveRollbackExecutionId,
    resolveRollbackRows,
    submittedRollbackPaths
} from '../src/utils/fileRollbackPlan';
import type {FileRollbackPlan} from '../src/services/fileRollback';

/**
 * 回滚清单的投影：卡片行 × 后端计划 → 能不能勾、为什么不能。
 *
 * <p>门禁本身全在后端（RESTORE / DELETE 可动盘，SKIP 带原因），这里只验「后端事实怎么摆放」，
 * 前端不重算任何一条。</p>
 */

function plan(...items: Array<Partial<FileRollbackPlan['items'][number]> & {action: any; filePath: string}>): FileRollbackPlan {
  return {
    executionId: 'e1',
    items: items.map(item => ({
      filePath: item.filePath,
      action: item.action,
      reason: item.reason ?? null,
      baseline: item.baseline ?? null,
      recordId: item.recordId ?? 'r1'
    }))
  };
}

test('resolveRollbackRows：只输出卡片上的行，计划里别的轮次文件不出现', () => {
  const rows = resolveRollbackRows(plan(
    {action: 'RESTORE', filePath: '/ws/a.ts', baseline: 'old\n'},
    {action: 'DELETE', filePath: '/ws/new.ts'},
    {action: 'RESTORE', filePath: '/ws/other-turn.ts'}
  ), ['/ws/a.ts', '/ws/new.ts']);

  assert.deepEqual(rows.map(row => row.filePath), ['/ws/a.ts', '/ws/new.ts'], '顺序沿用卡片，不含额外文件');
  assert.equal(rows[0].actionable, true);
  assert.equal(rows[1].actionable, true);
});

test('resolveRollbackRows：跳过项不可勾，原因取后端原文', () => {
  const rows = resolveRollbackRows(plan(
    {action: 'SKIP', filePath: '/ws/b.ts', reason: '执行结束后文件被改动过'}
  ), ['/ws/b.ts']);

  assert.equal(rows[0].actionable, false);
  assert.equal(rows[0].reason, '执行结束后文件被改动过');
});

test('resolveRollbackRows：计划里没有这一行时不给勾，也不编造原因', () => {
  const rows = resolveRollbackRows(plan(), ['/ws/ghost.ts']);

  assert.equal(rows[0].actionable, false, '没有门禁结论就当不可执行：勾了也写不进去');
  assert.equal(rows[0].reason, null, '原因交给界面补一句「计划里没有」，不在这里造业务文案');
});

test('resolveRollbackRows：空计划与 null 都不抛，行数仍按卡片给', () => {
  assert.equal(resolveRollbackRows(null, ['/ws/a.ts']).length, 1);
  assert.equal(resolveRollbackRows(plan(), []).length, 0);
});

test('defaultRollbackSelection：默认只勾能执行的，跳过的一条都不选', () => {
  const rows = resolveRollbackRows(plan(
    {action: 'RESTORE', filePath: '/ws/a.ts'},
    {action: 'SKIP', filePath: '/ws/b.ts', reason: '基线已过期，无法回滚'}
  ), ['/ws/a.ts', '/ws/b.ts']);

  // 跳过是后端的结论，不是可勾的选项：勾上就等于承诺一件做不到的事。
  assert.deepEqual(defaultRollbackSelection(rows), ['/ws/a.ts']);
});

test('submittedRollbackPaths：提交前剔除不可执行项，防止把跳过项当承诺发出去', () => {
  const rows = resolveRollbackRows(plan(
    {action: 'RESTORE', filePath: '/ws/a.ts'},
    {action: 'SKIP', filePath: '/ws/b.ts', reason: '该文件已回滚过'}
  ), ['/ws/a.ts', '/ws/b.ts']);

  assert.deepEqual(submittedRollbackPaths(rows, ['/ws/a.ts', '/ws/b.ts']), ['/ws/a.ts']);
});

test('resolveRollbackExecutionId：只有唯一执行才回填，其它一律 null', () => {
  assert.equal(resolveRollbackExecutionId(['e1', 'e1']), 'e1');
  assert.equal(resolveRollbackExecutionId(['e1', null, undefined, '']), 'e1', '空值不算另一个执行');
  assert.equal(resolveRollbackExecutionId(['e1', 'e2']), null, '两个执行说明数据异常，不许猜');
  assert.equal(resolveRollbackExecutionId([]), null);
  assert.equal(resolveRollbackExecutionId([null, '']), null);
});
