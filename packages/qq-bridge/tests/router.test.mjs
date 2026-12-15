import test from 'node:test';
import assert from 'node:assert/strict';
import { Router } from '../src/router.mjs';

function makeHarness() {
  const calls = [];
  const sent = [];
  let bindings = { bindings: {}, dedup: {} };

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
    subscribe(id, handlers) {
      calls.push({ type: 'subscribe', id });
      return { close: () => calls.push({ type: 'close', id }) };
    },
  };

  const onebot = {
    async sendPrivate(userId, text) { sent.push({ userId, text }); },
  };

  const config = {
    access: { allowUsers: [1001], allowGroups: [] },
    delivery: { maxChunkChars: 800, rateLimitPerMinute: 20 },
    sessions: { defaultWorkspaceId: 1 },
  };

  const router = new Router({ lingxi, onebot, config, state });
  return { router, calls, sent, state, lingxi };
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

test('非白名单 QQ：只回一句，不碰后端', async () => {
  const h = makeHarness();
  await h.router.handle(message({ userId: 2002 }));

  assert.equal(h.sent.length, 1);
  assert.match(h.sent[0].text, /只接受主人/);
  assert.deepEqual(h.calls, []);
});

test('群消息在 P1 直接忽略：不回话也不调后端', async () => {
  const h = makeHarness();
  await h.router.handle(message({ messageType: 'group', groupId: 9001, atSelf: true }));

  assert.deepEqual(h.calls, []);
  assert.deepEqual(h.sent, []);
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
