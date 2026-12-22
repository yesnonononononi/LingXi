import test from 'node:test';
import assert from 'node:assert/strict';
import {
    type ContextFactCard,
    ContextFactFeed,
    DEFAULT_CONTEXT_FACT_LIMIT,
    toContextFactCard,
} from '../src/utils/contextFacts';
import {useContextFacts} from '../src/composables/useContextFacts';

/** 造一条 CONTEXT_CHANGED：动态段被整段替换（框架契约：两侧全文都下发，但前端只留类别）。 */
function changedEvent(overrides: Record<string, unknown> = {}): {type: string} & Record<string, unknown> {
  return {
    type: 'CONTEXT_CHANGED',
    executionId: 'exec-1',
    contextRevision: 1,
    reasons: ['DYNAMIC_SECTIONS_CHANGED'],
    changedSections: {
      MEMORY: {oldContent: '旧记忆', newContent: '新记忆'},
    },
    currentLiveBlocks: 3,
    maxLiveBlocks: 8,
    prefixPreserved: true,
    ...overrides,
  };
}

test('CONTEXT_CHANGED 被翻译成一张变更卡：只留类别与活片段，两侧全文不进卡片', () => {
  const card = toContextFactCard(changedEvent(), 1000);
  assert.ok(card, 'CONTEXT_CHANGED 必须产出卡片');
  assert.equal(card.kind, 'changed');
  assert.deepEqual(card.changedKinds, ['MEMORY']);
  assert.deepEqual(card.reasons, ['DYNAMIC_SECTIONS_CHANGED']);
  assert.deepEqual(card.liveBlocks, {current: 3, max: 8});
  assert.equal(card.prefixPreserved, true);
  assert.equal(card.createdAt, 1000);
  assert.equal(card.summaryGeneration, null);
  assert.equal(card.messageCount, null);
  assert.equal(card.summary, null, '变更卡不带摘要正文：它只说哪几类动态段被改写');
  // 明细已从上位需求里删掉：卡片对象本身不得再夹带任何一侧正文
  const serialized = JSON.stringify(card);
  assert.equal(serialized.includes('旧记忆'), false);
  assert.equal(serialized.includes('新记忆'), false);
});

test('类别顺序按固定表输出，与后端 Map 的遍历顺序无关', () => {
  const card = toContextFactCard(changedEvent({
    changedSections: {
      TASK: {oldContent: 'a', newContent: 'b'},
      MCP: {oldContent: 'c', newContent: 'd'},
      MEMORY: {oldContent: 'e', newContent: 'f'},
    },
  }), 1);
  assert.deepEqual(card?.changedKinds, ['MCP', 'MEMORY', 'TASK']);
});

test('框架只给理由不给段明细时，类别为空列表而不是 undefined', () => {
  const card = toContextFactCard(changedEvent({changedSections: undefined}), 1);
  assert.deepEqual(card?.changedKinds, []);
});

test('prefixPreserved 缺省按「缓存前缀没了」处理：字段真缺失时不乐观', () => {
  const card = toContextFactCard(changedEvent({prefixPreserved: undefined}), 1);
  assert.equal(card?.prefixPreserved, false);
});

test('CONTEXT_REBUILT 被翻译成重建卡：代数与消息条数，且不给改动类别', () => {
  const card = toContextFactCard({
    type: 'CONTEXT_REBUILT',
    executionId: 'exec-2',
    contextRevision: 1,
    summaryGeneration: 2,
    messageCount: 7,
    summary: '## 已完成\n- 读取 A',
  }, 5);
  assert.ok(card);
  assert.equal(card.kind, 'rebuilt');
  assert.equal(card.summaryGeneration, 2);
  assert.equal(card.messageCount, 7);
  assert.equal(card.summary, '## 已完成\n- 读取 A', '重建卡带摘要正文，供卡片做预览');
  assert.deepEqual(card.changedKinds, [], '重建是整份历史被换掉，不是「改了哪几段」');
});

test('重建卡缺摘要字段或摘要空白时按「没有可预览内容」处理，卡片照样成立', () => {
  const legacy = toContextFactCard({
    type: 'CONTEXT_REBUILT',
    executionId: 'exec-2',
    contextRevision: 2,
    summaryGeneration: 1,
    messageCount: 4,
  }, 1);
  assert.equal(legacy?.summary, null, '旧后端不带 summary 字段，不能渲染出 undefined');

  const blank = toContextFactCard({
    type: 'CONTEXT_REBUILT',
    executionId: 'exec-2',
    contextRevision: 3,
    summaryGeneration: 1,
    messageCount: 4,
    summary: '   ',
  }, 1);
  assert.equal(blank?.summary, null, '空白摘要没有可预览内容');
});

test('不是这两类事实的事件一律返回 null，调用方据此继续走别的分支', () => {
  assert.equal(toContextFactCard({type: 'TEXT_DELTA'}, 1), null);
  assert.equal(toContextFactCard({type: 'CONTEXT_UPDATED'}, 1), null);
});

test('事实身份来自框架序号：载荷相同但修订号不同，是两条事实', () => {
  const base = toContextFactCard(changedEvent({contextRevision: 1}), 1);
  const redelivered = toContextFactCard(changedEvent({contextRevision: 1}), 999);
  const nextRevision = toContextFactCard(changedEvent({contextRevision: 2}), 1);

  assert.equal(base?.id, redelivered?.id, '同一条事实重投不换身份，时间戳也不参与');
  assert.notEqual(base?.id, nextRevision?.id,
    '载荷一模一样，但那是同一执行里的第二次修订 —— 载荷拼签名在这里会误合并');

  const sameRevisionOtherPayload = toContextFactCard(
    changedEvent({contextRevision: 1, currentLiveBlocks: 4, changedSections: {SKILL: {oldContent: 'x', newContent: 'y'}}}), 1);
  assert.equal(base?.id, sameRevisionOtherPayload?.id,
    '身份不跟着展示字段跑：改了渲染用的载荷不代表换了一条事实');

  assert.notEqual(
    toContextFactCard(changedEvent({executionId: 'exec-2'}), 1)?.id, base?.id,
    '不同执行各自从 1 开始编号');
  assert.notEqual(
    toContextFactCard({type: 'CONTEXT_REBUILT', executionId: 'exec-1', contextRevision: 1}, 1)?.id, base?.id,
    '同一序号上的变更与重建是两种事实');
});

test('重复投递的同一份事实不会叠出第二张卡', () => {
  const feed = new ContextFactFeed(3);
  const card = toContextFactCard(changedEvent(), 1) as ContextFactCard;
  assert.equal(feed.push(card), true);
  assert.equal(feed.push({...card, createdAt: 2}), false, '内容相同即同一事实，连卡片都不该重建');
  assert.equal(feed.list().length, 1);
});

test('超出上限时淘汰最旧的那张：新事实永远比旧事实更值得看', () => {
  const feed = new ContextFactFeed(2);
  for (const generation of [1, 2, 3]) {
    const card = toContextFactCard({
      type: 'CONTEXT_REBUILT', executionId: 'e', contextRevision: generation,
      summaryGeneration: generation, messageCount: generation,
    }, generation) as ContextFactCard;
    feed.push(card);
  }
  assert.deepEqual(feed.list().map(card => card.summaryGeneration), [2, 3]);
  assert.equal(DEFAULT_CONTEXT_FACT_LIMIT, 3);
});

test('连续涌入大量事实时队列严格封顶，不撑爆 DOM', () => {
  const feed = new ContextFactFeed();
  for (let i = 1; i <= 20; i++) {
    const card = toContextFactCard(changedEvent({contextRevision: i}), i) as ContextFactCard;
    feed.push(card);
  }
  assert.equal(feed.list().length, DEFAULT_CONTEXT_FACT_LIMIT);
  assert.deepEqual(
    feed.list().map(card => card.id),
    ['changed:exec-1:18', 'changed:exec-1:19', 'changed:exec-1:20'],
  );

  const snapshot = feed.list();
  snapshot.length = 0;
  assert.equal(feed.list().length, DEFAULT_CONTEXT_FACT_LIMIT, 'list 必须返回副本');
});

test('dismiss 只拿掉指定那张，别的提示不受牵连', () => {
  const feed = new ContextFactFeed(3);
  const first = toContextFactCard(changedEvent(), 1) as ContextFactCard;
  const second = toContextFactCard({
    type: 'CONTEXT_REBUILT', executionId: 'e', contextRevision: 2, summaryGeneration: 1, messageCount: 1,
  }, 2) as ContextFactCard;
  feed.push(first);
  feed.push(second);
  feed.dismiss(first.id);
  assert.deepEqual(feed.list().map(card => card.id), [second.id]);
});

test('Vue 外壳不加计时关闭逻辑，仅支持用户手动关闭', (t) => {
  t.mock.timers.enable({apis: ['setTimeout', 'Date']});
  const facts = useContextFacts();

  assert.equal(facts.accept({type: 'TEXT_DELTA'}), false, '无关事件必须放行给聊天状态机');
  assert.equal(facts.accept(changedEvent(), 10), true);
  assert.equal(facts.cards.value.length, 1);

  assert.equal(facts.accept(changedEvent(), 11), true, '重复事实不呈现，但它确实是上下文事实');
  assert.equal(facts.cards.value.length, 1);

  t.mock.timers.tick(3_600_000);
  assert.equal(facts.cards.value.length, 1, '经过任意长时间也不应自动关闭');

  facts.dismiss(facts.cards.value[0].id);
  assert.equal(facts.cards.value.length, 0);
});
