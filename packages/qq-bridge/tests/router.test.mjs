import test from 'node:test';
import assert from 'node:assert/strict';
import { Router } from '../src/router.mjs';

function makeHarness() {
  const calls = [];
  const sent = [];
  const handlers = new Map();
  let bindings = { bindings: {}, dedup: {} };
  let pending = [];

  const state = {
    loadBindings: () => bindings,
    saveBindings: (value) => { bindings = value; },
    snapshot: () => bindings,
  };

  const lingxi = {
    async createSession(workspaceId) {
      calls.push({ type: 'createSession', workspaceId });
      return { id: '1001', name: 'QQ 会话', runStatus: 'IDLE' };
    },
    async acceptCommand(args) {
      calls.push({ type: 'acceptCommand', args });
      return { sessionId: args.sessionId, turnId: 't1' };
    },
    async stop(id) { calls.push({ type: 'stop', id }); },
    async compact(id) { calls.push({ type: 'compact', id }); },
    async session(id) {
      calls.push({ type: 'session', id });
      return { id, name: '测试会话', runStatus: 'IDLE' };
    },
    async currentConfig() { return { permissionMode: 'APPROVAL_REQUIRED' }; },
    async bootstrap(id) {
      calls.push({ type: 'bootstrap', id });
      return { rootSessionId: id, toolCalls: pending };
    },
    async decide(args) {
      calls.push({ type: 'decide', args });
      return { decisionApplied: true };
    },
    subscribe(id, subscribeHandlers) {
      calls.push({ type: 'subscribe', id });
      handlers.set(id, subscribeHandlers);
      return { close: () => calls.push({ type: 'close', id }) };
    },
  };

  const onebot = {
    async sendPrivate(userId, text) { sent.push({ userId, text }); },
    async sendGroup(groupId, text) { sent.push({ groupId, text }); },
  };

  const config = {
    access: { allowUsers: [1001], allowGroups: [9001] },
    delivery: { maxChunkChars: 800, rateLimitPerMinute: 20 },
    sessions: { defaultWorkspaceId: 1 },
  };

  const router = new Router({ lingxi, onebot, config, state });
  return {
    router, calls, sent, state, lingxi,
    setPending: (cards) => { pending = cards; },
    emit: (sessionId, event, data) => handlers.get(sessionId)?.onEvent(event, data),
  };
}

const message = (overrides = {}) => ({
  messageType: 'private',
  userId: 1001,
  groupId: null,
  messageId: 1,
  text: '你好',
  atSelf: false,
  ...overrides,
});

const types = (calls) => calls.map((call) => call.type);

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

test('非白名单 QQ：只回一句，不碰后端', async () => {
  const h = makeHarness();
  await h.router.handle(message({ userId: 2002 }));

  assert.equal(h.sent.length, 1);
  assert.match(h.sent[0].text, /只接受主人/);
  assert.deepEqual(h.calls, []);
});

const groupMessage = (overrides = {}) => ({
  messageType: 'group',
  userId: 1001,
  groupId: 9001,
  messageId: 100,
  text: '帮我看看',
  atSelf: true,
  ...overrides,
});

test('群聊：白名单群 + @ 才处理，且固定按只读意图（mode=ASK）下发', async () => {
  const h = makeHarness();
  await h.router.handle(groupMessage({ messageId: 20 }));

  const accept = h.calls.find((call) => call.type === 'acceptCommand');
  assert.equal(accept.args.mode, 'ASK', '群聊必须只读，群里输出全员可见');
  assert.equal(h.state.snapshot().bindings['group:9001'].groupId, 9001);
  assert.equal(h.state.snapshot().bindings['qq:1001'], undefined, '群绑定不能占掉私聊绑定');
});

test('群聊不通过判定时一律静默：不回话也不调后端', async () => {
  const h = makeHarness();
  await h.router.handle(groupMessage({ atSelf: false, messageId: 21 }));
  await h.router.handle(groupMessage({ groupId: 9999, messageId: 22 }));
  await h.router.handle(groupMessage({ userId: 2002, messageId: 23 }));

  assert.deepEqual(h.calls, []);
  assert.deepEqual(h.sent, []);
});

test('群会话与私聊会话各自绑定，回复各回各家', async () => {
  const h = makeHarness();
  await h.router.handle(message({ messageId: 30 }));
  h.lingxi.createSession = async () => ({ id: '2001', name: '群会话', runStatus: 'IDLE' });
  await h.router.handle(groupMessage({ messageId: 31 }));

  assert.equal(h.state.snapshot().bindings['qq:1001'].sessionId, '1001');
  assert.equal(h.state.snapshot().bindings['group:9001'].sessionId, '2001');

  await h.router.handle(groupMessage({ messageId: 32, text: '/where' }));
  assert.equal(h.sent.at(-1).groupId, 9001);
  assert.match(h.sent.at(-1).text, /群聊只读/);
});

test('群会话的摘要与卡片发到群里', async () => {
  const h = makeHarness();
  h.lingxi.createSession = async () => ({ id: '2001' });
  await h.router.handle(groupMessage({ messageId: 40 }));

  await h.emit('2001', 'EXECUTION_STARTED', {});
  await h.emit('2001', 'AI_MESSAGE', { text: '群里的回答' });
  await h.emit('2001', 'EXECUTION_COMPLETED', {});

  assert.equal(h.sent.at(-1).groupId, 9001);
  assert.match(h.sent.at(-1).text, /群里的回答/);
});

test('私聊仍按 AUTO 下发（群聊的只读不能溢到私聊）', async () => {
  const h = makeHarness();
  await h.router.handle(message({ messageId: 50 }));

  assert.equal(h.calls.find((call) => call.type === 'acceptCommand').args.mode, 'AUTO');
});

test('首次发言：先建会话挂事件流，再下发（顺序不能反）', async () => {
  const h = makeHarness();
  await h.router.handle(message({ messageId: 10, text: '帮我看看' }));

  assert.deepEqual(types(h.calls), ['createSession', 'subscribe', 'acceptCommand']);
  const accept = h.calls[2].args;
  assert.equal(accept.sessionId, '1001');
  assert.equal(accept.input, '帮我看看');
  assert.equal(accept.mode, 'AUTO');
  assert.ok(accept.commandId, '必须带幂等键');
  assert.equal(h.state.snapshot().bindings['qq:1001'].sessionId, '1001');
  assert.deepEqual(h.sent, [], '正常受理不回话，等摘要');
});

test('第二条消息复用绑定，不重复建会话也不重复订阅', async () => {
  const h = makeHarness();
  await h.router.handle(message({ messageId: 10 }));
  await h.router.handle(message({ messageId: 11 }));

  assert.equal(h.calls.filter((call) => call.type === 'createSession').length, 1);
  assert.equal(h.calls.filter((call) => call.type === 'subscribe').length, 1);
  assert.equal(h.calls.filter((call) => call.type === 'acceptCommand').length, 2);
});

test('同一条 QQ 消息重投：commandId 复用（后端据此判重）', async () => {
  const h = makeHarness();
  await h.router.handle(message({ messageId: 10 }));
  await h.router.handle(message({ messageId: 10 }));
  await h.router.handle(message({ messageId: 11 }));

  const ids = h.calls.filter((call) => call.type === 'acceptCommand').map((call) => call.args.commandId);
  assert.equal(ids[0], ids[1]);
  assert.notEqual(ids[1], ids[2]);
});

test('排队回执与停止回执都要说人话', async () => {
  const h = makeHarness();
  h.lingxi.acceptCommand = async () => ({ sessionId: '1001', pendingId: 'p1' });
  await h.router.handle(message({ messageId: 1 }));
  assert.match(h.sent[0].text, /已排队/);

  const h2 = makeHarness();
  h2.lingxi.acceptCommand = async () => ({ sessionId: '1001', stopped: true });
  await h2.router.handle(message({ messageId: 1 }));
  assert.match(h2.sent[0].text, /已被停止/);
});

test('/where 回显会话、状态与全局档位', async () => {
  const h = makeHarness();
  await h.router.handle(message({ messageId: 1 }));
  await h.router.handle(message({ messageId: 2, text: '/where' }));

  const reply = h.sent.at(-1).text;
  assert.match(reply, /#1001/);
  assert.match(reply, /IDLE/);
  assert.match(reply, /APPROVAL_REQUIRED/);
});

test('/stop 打到后端并回执', async () => {
  const h = makeHarness();
  await h.router.handle(message({ messageId: 1 }));
  await h.router.handle(message({ messageId: 2, text: '/stop' }));

  assert.deepEqual(h.calls.find((call) => call.type === 'stop'), { type: 'stop', id: '1001' });
  assert.match(h.sent.at(-1).text, /已请求停止/);
});

test('/new 草稿期返回同一条时如实告知，不谎称已新建', async () => {
  const h = makeHarness();
  await h.router.handle(message({ messageId: 1 }));
  await h.router.handle(message({ messageId: 2, text: '/new' }));

  assert.match(h.sent.at(-1).text, /同一条/);
  assert.equal(h.calls.filter((call) => call.type === 'subscribe').length, 1);
});

test('/new 拿到新会话时改绑并重挂事件流', async () => {
  const h = makeHarness();
  await h.router.handle(message({ messageId: 1 }));
  h.lingxi.createSession = async () => ({ id: '2002', name: '新会话', runStatus: 'IDLE' });
  await h.router.handle(message({ messageId: 2, text: '/new' }));

  assert.equal(h.state.snapshot().bindings['qq:1001'].sessionId, '2002');
  assert.ok(h.calls.some((call) => call.type === 'close' && call.id === '1001'));
  assert.ok(h.calls.some((call) => call.type === 'subscribe' && call.id === '2002'));
  assert.match(h.sent.at(-1).text, /2002/);
});

test('/compact 打到后端', async () => {
  const h = makeHarness();
  await h.router.handle(message({ messageId: 1 }));
  await h.router.handle(message({ messageId: 2, text: '/compact' }));

  assert.deepEqual(h.calls.find((call) => call.type === 'compact'), { type: 'compact', id: '1001' });
});

test('未知命令回帮助，不下发', async () => {
  const h = makeHarness();
  await h.router.handle(message({ messageId: 1, text: '/nope' }));

  assert.deepEqual(h.calls, []);
  assert.match(h.sent[0].text, /可用命令/);
});

// ── P2：审批回流 ────────────────────────────────────────────────

test('执行暂停 → 拉未决卡片 → 公告 A1；/ok A1 带上版本去决策', async () => {
  const h = makeHarness();
  await h.router.handle(message({ messageId: 1 }));

  h.setPending([commandCard({ version: 7 })]);
  await h.emit('1001', 'EXECUTION_SUSPENDED', {});

  const cardText = h.sent.at(-1).text;
  assert.match(cardText, /待审批 A1 · 执行命令/);
  assert.match(cardText, /rm -rf \.\/tmp/);

  await h.router.handle(message({ messageId: 2, text: '/ok A1' }));

  const decide = h.calls.find((call) => call.type === 'decide');
  assert.equal(decide.args.action, 'APPROVE');
  assert.equal(decide.args.toolCallId, 'tc-1');
  assert.equal(decide.args.conversationId, '1001');
  assert.equal(decide.args.expectedVersion, 7, '版本必须照卡片原值传');
  assert.ok(decide.args.commandId);
  assert.match(h.sent.at(-1).text, /已批准 A1/);
});

test('/no A1 走 REJECT', async () => {
  const h = makeHarness();
  await h.router.handle(message({ messageId: 1 }));
  h.setPending([commandCard()]);
  await h.emit('1001', 'EXECUTION_SUSPENDED', {});

  await h.router.handle(message({ messageId: 2, text: '/no a1' }));

  assert.equal(h.calls.find((call) => call.type === 'decide').args.action, 'REJECT');
});

test('两张卡挂着时裸 /ok 必须被拒，要求指明编号', async () => {
  const h = makeHarness();
  await h.router.handle(message({ messageId: 1 }));
  h.setPending([commandCard(), choiceCard()]);
  await h.emit('1001', 'EXECUTION_SUSPENDED', {});

  await h.router.handle(message({ messageId: 2, text: '/ok' }));

  assert.equal(h.calls.filter((call) => call.type === 'decide').length, 0, '绝不默认批一张');
  assert.match(h.sent.at(-1).text, /请指明编号：A1 \/ A2/);
});

test('只有一张卡时裸 /ok 可以直接批', async () => {
  const h = makeHarness();
  await h.router.handle(message({ messageId: 1 }));
  h.setPending([commandCard()]);
  await h.emit('1001', 'EXECUTION_SUSPENDED', {});

  await h.router.handle(message({ messageId: 2, text: '/ok' }));

  assert.equal(h.calls.find((call) => call.type === 'decide').args.toolCallId, 'tc-1');
});

test('选择题：/ans A1 2 把编号换成选项原文，action=ANSWER', async () => {
  const h = makeHarness();
  await h.router.handle(message({ messageId: 1 }));
  h.setPending([choiceCard()]);
  await h.emit('1001', 'EXECUTION_SUSPENDED', {});

  await h.router.handle(message({ messageId: 2, text: '/ans A1 2' }));

  const decide = h.calls.find((call) => call.type === 'decide');
  assert.equal(decide.args.action, 'ANSWER');
  assert.equal(decide.args.text, '乙方案');
  assert.equal(decide.args.expectedVersion, 3);
});

test('选择题上发 /ok 会被拦下并提示用 /ans', async () => {
  const h = makeHarness();
  await h.router.handle(message({ messageId: 1 }));
  h.setPending([choiceCard()]);
  await h.emit('1001', 'EXECUTION_SUSPENDED', {});

  await h.router.handle(message({ messageId: 2, text: '/ok A1' }));

  assert.equal(h.calls.filter((call) => call.type === 'decide').length, 0);
  assert.match(h.sent.at(-1).text, /这张是选择题/);
});

test('编号不认识、或压根没卡时，如实说', async () => {
  const h = makeHarness();
  await h.router.handle(message({ messageId: 1 }));
  await h.router.handle(message({ messageId: 2, text: '/ok A9' }));
  assert.match(h.sent.at(-1).text, /没有编号 A9/);

  await h.router.handle(message({ messageId: 3, text: '/ok' }));
  assert.match(h.sent.at(-1).text, /现在没有待审批的卡片/);
});

test('决策被 4090 拒：回人话并重新同步卡片版本', async () => {
  const h = makeHarness();
  await h.router.handle(message({ messageId: 1 }));
  h.setPending([commandCard({ version: 1 })]);
  await h.emit('1001', 'EXECUTION_SUSPENDED', {});
  const bootstrapBefore = h.calls.filter((call) => call.type === 'bootstrap').length;

  h.lingxi.decide = async () => {
    const error = new Error('STATE_CONFLICT');
    error.code = 4090;
    throw error;
  };
  h.setPending([commandCard({ version: 2 })]);
  await h.router.handle(message({ messageId: 2, text: '/ok A1' }));

  assert.match(h.sent.at(-1).text, /已被别处更新/);
  assert.equal(h.calls.filter((call) => call.type === 'bootstrap').length, bootstrapBefore + 1);

  // 版本对齐后，同一个编号能直接重试成功
  h.lingxi.decide = async (args) => { h.calls.push({ type: 'decide', args }); return { decisionApplied: true }; };
  await h.router.handle(message({ messageId: 3, text: '/ok A1' }));
  assert.equal(h.calls.at(-1).args.expectedVersion, 2);
});

test('READY（重连/重启）时把已有未决卡片补齐公告，且不重复公告', async () => {
  const h = makeHarness();
  await h.router.handle(message({ messageId: 1 }));
  h.setPending([commandCard()]);

  await h.emit('1001', 'READY', { rootSessionId: '1001' });
  const announced = h.sent.length;
  assert.match(h.sent.at(-1).text, /A1/);

  await h.emit('1001', 'READY', { rootSessionId: '1001' });
  assert.equal(h.sent.length, announced, '同一张卡不该公告两遍');
});

test('已不再 pending 的卡片不公告', async () => {
  const h = makeHarness();
  await h.router.handle(message({ messageId: 1 }));
  h.setPending([commandCard({ pending: false })]);
  await h.emit('1001', 'READY', { rootSessionId: '1001' });

  assert.deepEqual(h.sent, []);
});

test('批掉一张后杀掉死卡：剩下的单卡可以直接裸 /ok', async () => {
  const h = makeHarness();
  await h.router.handle(message({ messageId: 1 }));
  h.setPending([commandCard(), commandCard({ id: 'tc-2', content: { kind: 'COMMAND', command: 'rm -rf ./tmp2' } })]);
  await h.emit('1001', 'EXECUTION_SUSPENDED', {});

  await h.router.handle(message({ messageId: 2, text: '/no A1' }));
  // 死卡不摘牌的话这里会回「现在有 2 张…请指明编号」，裸 /ok 永远用不了
  await h.router.handle(message({ messageId: 3, text: '/ok' }));

  const decides = h.calls.filter((call) => call.type === 'decide');
  assert.equal(decides.length, 2, '第二次裸 /ok 必须真的发出决策');
  assert.equal(decides.at(-1).args.toolCallId, 'tc-2');
});

test('后端说已有结论（4091）时把那张卡摘牌', async () => {
  const h = makeHarness();
  await h.router.handle(message({ messageId: 1 }));
  h.setPending([commandCard()]);
  await h.emit('1001', 'EXECUTION_SUSPENDED', {});

  h.lingxi.decide = async () => {
    const error = new Error('ALREADY_DECIDED');
    error.code = 4091;
    throw error;
  };
  await h.router.handle(message({ messageId: 2, text: '/ok A1' }));
  assert.match(h.sent.at(-1).text, /已经有结论了/);

  await h.router.handle(message({ messageId: 3, text: '/ok' }));
  assert.match(h.sent.at(-1).text, /现在没有待审批的卡片/, '已决的卡不能继续占着编号台');
});
