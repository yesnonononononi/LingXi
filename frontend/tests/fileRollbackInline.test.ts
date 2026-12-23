import assert from 'node:assert/strict';
import test from 'node:test';
import {readFileSync} from 'node:fs';
import {fileURLToPath} from 'node:url';

/**
 * 「本轮改动」清单里勾选部分文件回滚的静态契约。
 *
 * <p>这套交互的错法都很安静：勾选框没左侧、勾中的不是提交的、点了入口就写盘、
 * 自己编个成功状态。渲染快照表达不了这些，所以直接钉源码里的结构与调用顺序。</p>
 */
const card = readFileSync(
  fileURLToPath(new URL('../src/components/chat/TurnFileChangeCard.vue', import.meta.url)),
  'utf8'
);
const rollback = readFileSync(
  fileURLToPath(new URL('../src/composables/useFileRollback.ts', import.meta.url)),
  'utf8'
);

test('勾选入口：请求只走 composable，卡片自己不发请求', () => {
  assert.doesNotMatch(card, /FileRollbackAPI/, '接口调用只能出现在 composable 里');
  assert.match(card, /useFileRollback/, '卡片必须复用同一个状态机');
});

test('勾选态：checkbox 在行左侧，且只有能回滚的行可勾', () => {
  const checkbox = card.indexOf('data-testid="turn-file-change-check"');
  const name = card.indexOf('{{ row.name }}');
  assert.ok(checkbox > 0, '勾选态必须渲染勾选框');
  assert.ok(checkbox < name, '勾选框排在文件名之前（行左侧）');
  assert.match(card, /:disabled="!gate\(row\)\.actionable"/, '不可回滚的行必须禁用，不能勾成假承诺');
  assert.match(card, /@change="rollback\.toggle\(row\.filePath\)"/, '勾选状态只由状态机持有');
});

test('勾选态：不可回滚的行显示后端给的原因，不自己解释', () => {
  assert.match(card, /data-testid="turn-file-change-skip-reason"/);
  assert.match(card, /gate\(row\)\.reason \?\? t\('turnFileChanges\.rollbackNoConclusion'\)/,
    '原因取后端原文，缺失才补一句「计划里没有」');
});

test('两段式：先 preview 拿门禁结论，再提交勾中的文件', () => {
  const preview = rollback.indexOf('FileRollbackAPI.preview(');
  const submit = rollback.indexOf('FileRollbackAPI.rollback(');
  assert.ok(preview > 0 && submit > preview, 'rollback 只能在 preview 之后（源码顺序即调用顺序）');
  assert.match(rollback, /submittedRollbackPaths\(rows\.value, selected\.value\)/,
    '提交清单必须来自勾选 ∩ 可执行，不能把整卡一起发出去');
  assert.match(rollback, /FileRollbackAPI\.rollback\(executionId, paths\)/);
});

test('结果只认后端逐文件回执，不做乐观渲染', () => {
  assert.match(rollback, /response\.data/, '结果必须来自接口回执');
  assert.doesNotMatch(rollback, /success\s*=\s*true/);
  assert.match(rollback, /outcomes\.filter/, '成功/失败数按后端逐文件 outcomes 统计');
  assert.doesNotMatch(card, /file-rollback-result/, '回滚完成后不再在卡片内嵌结果确认框');
});

test('回滚交互不再走弹窗组件', () => {
  assert.doesNotMatch(card, /FileRollbackDialog/, '弹窗已被清单内联勾选取代');
});
