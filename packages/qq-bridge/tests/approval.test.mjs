import test from 'node:test';
import assert from 'node:assert/strict';
import { PendingCards, renderCard, describeDecisionError } from '../src/approval.mjs';

const commandCard = (overrides = {}) => ({
  id: 'tc-1',
  conversationId: '1001',
  toolName: 'execute_command',
  pending: true,
  version: 1,
  allowedActions: ['APPROVE', 'REJECT'],
  content: { kind: 'COMMAND', command: 'rm -rf ./tmp', intention: '清缓存' },
  ...overrides,
});

const choiceCard = (overrides = {}) => ({
  id: 'tc-2',
  conversationId: '1001',
  toolName: 'require_choice',
  pending: true,
  version: 3,
  allowedActions: ['ANSWER'],
  content: { kind: 'CHOICE', question: '要哪个？', options: ['甲方案', '乙方案'] },
  ...overrides,
});

test('编号台：A1 / A2 递增，同一张卡不重复登记', () => {
  const desk = new PendingCards();
  assert.equal(desk.register(commandCard()).shortId, 'A1');
  assert.equal(desk.register(choiceCard()).shortId, 'A2');
  assert.equal(desk.register(commandCard()), null, '同一 toolCallId 再登记返回 null');
  assert.equal(desk.size(), 2);
  assert.deepEqual(desk.shortIds(), ['A1', 'A2']);
});

test('编号台：版本冲突后重新登记只刷新 version，不换编号', () => {
  const desk = new PendingCards();
  desk.register(commandCard({ version: 1 }));
  assert.equal(desk.register(commandCard({ version: 2 })), null);
  assert.equal(desk.resolve('A1').version, 2);
});

test('编号台：已决卡片摘牌后不再占号，size() 回到真实待批数', () => {
  const desk = new PendingCards();
  desk.register(commandCard());
  desk.register(choiceCard());
  desk.retire('tc-1');

  assert.equal(desk.size(), 1);
  assert.deepEqual(desk.shortIds(), ['A2']);
  assert.equal(desk.resolve('A1'), null, '摘牌后旧编号必须失效');
  assert.equal(desk.single().shortId, 'A2', '只剩一张时 single() 才可用');
  desk.retire('tc-1');
  assert.equal(desk.size(), 1, '重复摘牌不能误删别人');
});

test('编号台：对账只摘掉不在未决清单里的卡片', () => {
  const desk = new PendingCards();
  desk.register(commandCard());
  desk.register(choiceCard());

  desk.reconcile(['tc-2']);

  assert.equal(desk.resolve('A1'), null, '不在清单里的卡被桌面端批了或轮次结束了');
  assert.equal(desk.resolve('A2').toolCallId, 'tc-2');
});

test('编号台：小写编号也能查到；单卡时 single() 可用', () => {
  const desk = new PendingCards();
  desk.register(commandCard());
  assert.equal(desk.resolve('a1').toolCallId, 'tc-1');
  assert.equal(desk.single().shortId, 'A1');
  desk.register(choiceCard());
  assert.equal(desk.single(), null, '多于一张时 single() 必须为 null，绝不能默认挑一张');
});

test('渲染：命令卡带命令原文、意图与回复指引', () => {
  const text = renderCard(commandCard(), 'A1');
  assert.match(text, /待审批 A1 · 执行命令/);
  assert.match(text, /rm -rf \.\/tmp/);
  assert.match(text, /意图：清缓存/);
  assert.match(text, /\/ok A1/);
  assert.match(text, /\/no A1/);
});

test('渲染：选择题带编号选项，指引是 /ans', () => {
  const text = renderCard(choiceCard(), 'A2');
  assert.match(text, /选择 A2/);
  assert.match(text, /要哪个？/);
  assert.match(text, /1\. 甲方案/);
  assert.match(text, /2\. 乙方案/);
  assert.match(text, /\/ans A2/);
  assert.doesNotMatch(text, /\/ok/);
});

test('渲染：写文件卡显示路径', () => {
  const card = {
    id: 'tc-3', conversationId: '1', toolName: 'write_file', pending: true, version: 1,
    allowedActions: ['APPROVE', 'REJECT'],
    content: { kind: 'FILE_WRITE', path: 'src/main.mjs' },
  };
  assert.match(renderCard(card, 'A3'), /写文件[\s\S]*src\/main\.mjs/);
});

test('决策业务码翻译：4090~4095 都有人话，其它返回 null', () => {
  for (const code of [4090, 4091, 4092, 4093, 4094, 4095]) {
    assert.ok(describeDecisionError(code), `code ${code} 缺文案`);
  }
  assert.equal(describeDecisionError(500), null);
  assert.equal(describeDecisionError(undefined), null);
});
