/**
 * 结果判别层：真实回执样本 → 展示分支。
 *
 * <p>样本字段抄自后端实现实测（`.lingxi/design/tool-result-inventory.md`），
 * 不是编的形状。判别错了不会报错、只会显示错东西，所以这条映射必须单独守住。</p>
 */
import test from 'node:test';
import assert from 'node:assert/strict';
import {resolveChecklistShape, resolveWikiShape} from '../src/utils/toolResultShapes';
import {AgentToolName} from '../src/utils/toolNames';

test('清单：写回执与快照按 stepCount / checklist 键区分，checklist 为 null 仍是快照', () => {
  const receipt = {checklistId: '2127617122686447616', status: 'ACTIVE', progressVersion: 0, stepCount: 9, openStepCount: 9, hint: '从第 1 步开始'};
  assert.equal(resolveChecklistShape(receipt), 'receipt');

  const snapshot = {checklist: {checklistId: '2127617122686447616', steps: []}, hint: '清单运行中'};
  assert.equal(resolveChecklistShape(snapshot), 'snapshot');
  // 空清单也是快照分支：判据是「有这个键」，不是「值非空」，否则用户只能看到裸 JSON。
  assert.equal(resolveChecklistShape({checklist: null, hint: '未选项目'}), 'snapshot');

  assert.equal(resolveChecklistShape(null), 'none');
  assert.equal(resolveChecklistShape({hint: '只有提示'}), 'none');
});

test('wiki：写入回执凭 wikiName，其余三种必须带工具名', () => {
  const writeReceipt = {wikiName: '前端架构与工具展示.md', mode: 'APPEND', created: false, lines: 120, estimatedTokens: 1593, maxTokens: 3000, totalWikis: 72, plusLines: 3, minusLines: 1, warnings: []};
  assert.equal(resolveWikiShape(writeReceipt, AgentToolName.WriteWiki), 'write');
  assert.equal(resolveWikiShape(writeReceipt, AgentToolName.EditWiki), 'write');

  // 与写入回执共享 maxTokens，只能靠工具名分开；拿错工具名就必须退回兜底而不是画错回执。
  const userMemory = {mode: 'APPEND', lines: 5, estimatedTokens: 120, maxTokens: 3000, autoCompacted: false, warnings: []};
  assert.equal(resolveWikiShape(userMemory, AgentToolName.WriteUserMemory), 'user-memory');
  assert.equal(resolveWikiShape(userMemory, AgentToolName.WriteWiki), 'none');

  const hits = {keyword: '渲染', total: 1, returned: 1, wikis: [{wikiName: 'a.md', snippet: '命中片段'}]};
  assert.equal(resolveWikiShape(hits, AgentToolName.SearchWiki), 'search');
  assert.equal(resolveWikiShape({keyword: '渲染', total: 0, returned: 0, wikis: []}, AgentToolName.SearchWiki), 'none');

  const catalog = {total: 72, returned: 30, wikis: ['a.md', 'b.md'], mergeReminder: null};
  assert.equal(resolveWikiShape(catalog, AgentToolName.LoadMemory), 'catalog');
  // 正文分支解析不出对象，必须落兜底（正文本身走文本 pre）。
  assert.equal(resolveWikiShape(null, AgentToolName.LoadMemory), 'none');
});
