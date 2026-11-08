/**
 * 主进程侧会话簿记测试（T06-C）：attach 覆盖旧会话、旧代次事件不再回传、同一 webContents
 * 只保留一份订阅、unwatch 后不再回传。
 *
 * <p>为什么不走 Electron：`registerProjectPagePreview` 只依赖 `{ipcMain, getWindow}` 两件能力，
 * 用假实现就足以驱动真实的 `attach / detach / emit` 逻辑。真正需要真机的那一半（内层页面会不会被写）
 * 由 `tests/glidePhase2.driver.cjs` 覆盖。</p>
 */
const assert = require('node:assert/strict');
const {EventEmitter} = require('node:events');
const test = require('node:test');

const {
  registerProjectPagePreview,
  shouldDetach,
  resolveAttachState,
  CHANNELS,
} = require('../electron/project-page-preview.cjs');

const PAGE_ORIGIN = 'http://localhost:5199';
const EDITOR_ORIGIN = 'http://127.0.0.1:7800';

/**
 * 造假 webContents：只实现 attach/detach/emit 用到的能力，并记录 send 出去的载荷。
 *
 * @param {number} id webContents id。
 * @returns {object} 假 webContents。
 */
function createFakeWebContents(id) {
  const emitter = new EventEmitter();
  const sent = [];
  return {
    id,
    sent,
    isDestroyed: () => false,
    send: (channel, payload) => {
      sent.push({channel, payload});
    },
    on: (name, handler) => emitter.on(name, handler),
    removeListener: (name, handler) => emitter.removeListener(name, handler),
    listenerCount: (name) => emitter.listenerCount(name),
    emit: (...args) => emitter.emit(...args),
    mainFrame: {frames: []},
  };
}

/**
 * 造假 ipcMain：把 handler 存起来，测试里直接调用。
 *
 * @returns {object} 假 ipcMain。
 */
function createFakeIpcMain() {
  const handlers = new Map();
  return {
    handle: (channel, handler) => handlers.set(channel, handler),
    removeHandler: (channel) => handlers.delete(channel),
    handlers,
  };
}

/**
 * 造一套 `{ipcMain, getWindow}` 并注册预览 IPC。
 *
 * @param {object} webContents 主窗口的假 webContents。
 * @returns {{invoke: Function, close: Function, webContents: object}} 调用器。
 */
function setup(webContents) {
  const ipcMain = createFakeIpcMain();
  const window = {isDestroyed: () => false, webContents};
  const registration = registerProjectPagePreview({ipcMain, getWindow: () => window});
  const event = {sender: webContents, senderFrame: webContents.mainFrame};
  return {
    webContents,
    close: () => registration.close(),
    /**
     * 调一个 IPC handler（模拟主窗口主 frame 调用）。
     *
     * @param {string} channel 通道名。
     * @param {object} [request] 请求体。
     * @returns {Promise<object>} handler 返回。
     */
    invoke: async (channel, request) => {
      const handler = ipcMain.handlers.get(channel);
      assert.ok(handler, `通道 ${channel} 必须已注册`);
      return handler(event, request);
    },
  };
}

test('shouldDetach: 同一 webContents 才需要摘旧会话，不同窗口各自独立', () => {
  assert.equal(shouldDetach(null, {key: 1}), false, '没有旧会话时无需摘');
  assert.equal(shouldDetach({key: 1}, {key: 1}), true, '同一 webContents 重新订阅必须摘旧的');
  assert.equal(shouldDetach({key: 1}, {key: 2}), false, '不同 webContents 互不影响');
  assert.equal(shouldDetach({key: 1}, null), false, '没有新会话时不摘');
});

test('resolveAttachState: 覆盖时带出旧代次与新代次（排障用）', () => {
  assert.deepEqual(
    resolveAttachState({key: 1, generation: 3}, {key: 1, generation: 4}),
    {detachPrevious: true, previousGeneration: 3, nextGeneration: 4},
  );
  assert.deepEqual(
    resolveAttachState(undefined, {key: 1, generation: 1}),
    {detachPrevious: false, previousGeneration: null, nextGeneration: 1},
  );
});

test('attach 覆盖旧会话：旧监听被摘，同一 webContents 只保留一份订阅', async () => {
  const webContents = createFakeWebContents(7);
  const app = setup(webContents);
  try {
    await app.invoke(CHANNELS.watch, {origin: PAGE_ORIGIN, generation: 1});
    assert.equal(webContents.listenerCount('did-fail-load'), 1, '第一次订阅应挂一条 did-fail-load 监听');

    // 换代：同一 webContents 用新一代再订阅一次。
    await app.invoke(CHANNELS.watch, {origin: PAGE_ORIGIN, generation: 2});
    assert.equal(
      webContents.listenerCount('did-fail-load'),
      1,
      '覆盖后仍应只有一条订阅（旧监听必须被摘掉）',
    );
    assert.equal(webContents.listenerCount('did-frame-navigate'), 1, 'did-frame-navigate 同样不得累积');
    assert.equal(webContents.listenerCount('did-frame-finish-load'), 1, 'did-frame-finish-load 同样不得累积');
    assert.equal(webContents.listenerCount('destroyed'), 1, 'destroyed 同样不得累积');

    // 旧代的事件不得回传：覆盖后一次 frame 事件只能推一条，且带**新**代次。
    webContents.emit('did-fail-load', {}, -102, 'ERR_CONNECTION_REFUSED', `${PAGE_ORIGIN}/notes`, false);
    const failures = webContents.sent.filter((item) => item.payload.type === 'did-fail-load');
    assert.equal(failures.length, 1, '一次 frame 事件只能回传一条（旧订阅不得再推一遍）');
    assert.equal(failures[0].payload.generation, 2, '回传的事件必须带新代次');
  } finally {
    app.close();
  }
});

test('attach 覆盖旧会话：旧 editorOrigin 的失败不再被归因回传', async () => {
  const webContents = createFakeWebContents(8);
  const app = setup(webContents);
  try {
    await app.invoke(CHANNELS.watch, {origin: PAGE_ORIGIN, editorOrigin: EDITOR_ORIGIN, generation: 1});
    // 切会话：新的订阅只认新的 page origin / 新编辑器 origin。
    const nextEditor = 'http://127.0.0.1:7811';
    await app.invoke(CHANNELS.watch, {origin: 'http://localhost:5200', editorOrigin: nextEditor, generation: 2});
    webContents.sent.length = 0;
    // 旧编辑器 origin 的失败：不属于当前订阅的任何一层，必须被忽略。
    webContents.emit('did-fail-load', {}, -27, 'ERR_BLOCKED_BY_RESPONSE', `${EDITOR_ORIGIN}/`, false);
    assert.equal(webContents.sent.length, 0, '旧会话的 origin 不得再被归因回传');
    // 新编辑器 origin 的失败：正常回传且带 layer=editor 与新代次。
    webContents.emit('did-fail-load', {}, -27, 'ERR_BLOCKED_BY_RESPONSE', `${nextEditor}/`, false);
    assert.equal(webContents.sent.length, 1);
    assert.equal(webContents.sent[0].payload.layer, 'editor');
    assert.equal(webContents.sent[0].payload.generation, 2);
  } finally {
    app.close();
  }
});

test('unwatch 之后不再回传（监听真的摘干净了）', async () => {
  const webContents = createFakeWebContents(9);
  const app = setup(webContents);
  try {
    await app.invoke(CHANNELS.watch, {origin: PAGE_ORIGIN, generation: 1});
    await app.invoke(CHANNELS.unwatch);
    assert.equal(webContents.listenerCount('did-fail-load'), 0, 'unwatch 后不得残留监听');
    webContents.sent.length = 0;
    webContents.emit('did-fail-load', {}, -102, 'ERR_CONNECTION_REFUSED', `${PAGE_ORIGIN}/notes`, false);
    assert.equal(webContents.sent.length, 0, 'unwatch 之后任何 frame 事件都不得回传');
  } finally {
    app.close();
  }
});

test('主 frame 的事件不算项目页面事件，多窗口也不串', async () => {
  const first = createFakeWebContents(10);
  const second = createFakeWebContents(11);
  const appFirst = setup(first);
  const appSecond = setup(second);
  try {
    await appFirst.invoke(CHANNELS.watch, {origin: PAGE_ORIGIN, generation: 1});
    await appSecond.invoke(CHANNELS.watch, {origin: 'http://localhost:5200', generation: 5});
    // 主 frame 的失败不推。
    first.emit('did-fail-load', {}, -102, 'ERR_CONNECTION_REFUSED', `${PAGE_ORIGIN}/`, true);
    assert.equal(first.sent.length, 0, '主 frame 的失败不属于项目页面');
    // 子 frame 命中本窗口 origin 才推，且两个窗口互不串。
    first.emit('did-fail-load', {}, -102, 'ERR_CONNECTION_REFUSED', `${PAGE_ORIGIN}/notes`, false);
    assert.equal(first.sent.length, 1);
    assert.equal(second.sent.length, 0, '另一窗口不得收到本窗口的事件');
  } finally {
    appFirst.close();
    appSecond.close();
  }
});

test('注册/注销契约：close 后不再有 handler', () => {
  const webContents = createFakeWebContents(12);
  const ipcMain = createFakeIpcMain();
  const window = {isDestroyed: () => false, webContents};
  const registration = registerProjectPagePreview({ipcMain, getWindow: () => window});
  assert.ok(ipcMain.handlers.has(CHANNELS.watch));
  assert.ok(ipcMain.handlers.has(CHANNELS.unwatch));
  registration.close();
  assert.equal(ipcMain.handlers.has(CHANNELS.watch), false, 'close 必须摘掉 watch handler');
  assert.equal(ipcMain.handlers.has(CHANNELS.unwatch), false, 'close 必须摘掉 unwatch handler');
});
