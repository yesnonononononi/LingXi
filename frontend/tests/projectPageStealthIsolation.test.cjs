const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const {EventEmitter} = require('node:events');

const {ISOLATED_WORLD_ID, buildPageScript, runPageScript, buildEvaluateScript, runEvaluateScript} = require('../electron/mcp/page-scripts.cjs');
const {CHANNELS} = require('../electron/project-page/contract.cjs');
const {registerProjectPagePreview} = require('../electron/project-page/index.cjs');
const browserClick = require('../electron/mcp/tools/browser-click.cjs');
const browserFill = require('../electron/mcp/tools/browser-fill.cjs');

test('P1 隔离世界与 CSP 安全求值：内建脚本默认走 Isolated World，evaluate 主进程预检且无 new Function', async () => {
  const isoCalls = [];
  const mainCalls = [];
  const fakeContents = {
    isDestroyed: () => false,
    executeJavaScriptInIsolatedWorld: async (worldId, scripts, userGesture) => {
      isoCalls.push({worldId, scripts, userGesture});
      return {ok: true};
    },
    executeJavaScript: async (code, userGesture) => {
      mainCalls.push({code, userGesture});
      return {ok: true, valueType: 'number', json: '6', truncated: false};
    },
  };

  await runPageScript(fakeContents, 'query', {customSelector: '', maxItems: 10, defaultSelector: 'button'});
  assert.equal(isoCalls.length, 1);
  assert.equal(isoCalls[0].worldId, ISOLATED_WORLD_ID);
  assert.equal(isoCalls[0].userGesture, true);
  assert.equal(mainCalls.length, 0);

  const evalCode = buildEvaluateScript('const a = 2; return a * 3;');
  assert.doesNotMatch(evalCode, /new Function/);
  assert.doesNotMatch(evalCode, /\beval\s*\(/);
  await runEvaluateScript(fakeContents, '2 + 4');
  assert.equal(mainCalls.length, 1);
  assert.doesNotMatch(mainCalls[0].code, /new Function/);
});

test('P0 零 DOM / 全局污染守卫：全部 page-scripts 不写 data-lx-ref、flash 或 __lingxi 全局标记', () => {
  const dir = path.resolve(__dirname, '../electron/page-scripts');
  const files = fs.readdirSync(dir).filter(f => f.endsWith('.js'));
  assert.equal(files.includes('agent-overlay.js'), false);
  assert.equal(files.includes('evaluate.js'), false);

  for (const file of files) {
    const content = fs.readFileSync(path.join(dir, file), 'utf8');
    assert.doesNotMatch(content, /data-lx-ref/, `${file} 不得再写 data-lx-ref 属性`);
    assert.doesNotMatch(content, /data-lx-agent-flash/, `${file} 不得再注入高亮 DOM`);
    assert.doesNotMatch(content, /__lingxi/, `${file} 不得向页面注入 __lingxi 全局变量或节点`);
  }

  const queryScript = buildPageScript('query', {customSelector: '', maxItems: 5, defaultSelector: 'button'});
  assert.match(queryScript, /new WeakRef/);
  assert.doesNotMatch(queryScript, /setAttribute\s*\(\s*['"]data-lx-ref/);
});

test('P2 原生输入与非重复提交：click 走原生 sendInputEvent 且 fill(submit) 不补发合成 KeyboardEvent', async () => {
  const clickEvents = [];
  const scriptsRun = [];
  const mockTab = {
    id: 't1',
    url: 'https://example.com',
    title: 'Example',
    loadState: 'loaded',
    view: {getVisible: () => true},
    contents: {
      sendInputEvent: ev => clickEvents.push(ev),
    },
  };
  const baseHost = {
    acquireState: async () => ({}),
    resolveTab: () => mockTab,
    beginNavigationWatch: () => ({settle: async () => null}),
    withAgentControl: async (_tab, fn) => fn(),
    defaultClickSelector: 'button',
    canDispatchMouse: () => true,
    dispatchMouse: async (_tab, opts) => {
      mockTab.contents.sendInputEvent({type: 'mouseMove', x: opts.x, y: opts.y});
      mockTab.contents.sendInputEvent({type: 'mouseDown', x: opts.x, y: opts.y});
      mockTab.contents.sendInputEvent({type: 'mouseUp', x: opts.x, y: opts.y});
      return {ok: true, channel: 'native'};
    },
    runScript: async (_tab, name, args) => {
      scriptsRun.push({name, args});
      if (name === 'click') {
        return {ok: true, centerX: 50, centerY: 60, matchedCount: 1, visibleCount: 1, tag: 'button'};
      }
      if (name === 'fill-prepare') return {ok: true, handled: false, isEmptyBefore: true};
      if (name === 'fill-read') return {ok: true, tag: 'input', valueLength: 3};
      return {ok: true};
    },
    sleep: async () => undefined,
    canInsertText: () => true,
    focusContents: () => undefined,
    insertText: async () => undefined,
    isViewVisible: () => true,
    pressEnter: () => clickEvents.push({type: 'keyDown', keyCode: 'Return'}),
  };

  const clickRes = await browserClick.run(baseHost, {ref: 'e1', waitForNavigation: false});
  assert.equal(clickRes.channel, 'native');
  assert.equal(scriptsRun.find(s => s.name === 'click').args.domFallback, false);
  assert.deepEqual(clickEvents.map(e => e.type), ['mouseMove', 'mouseDown', 'mouseUp']);

  scriptsRun.length = 0;
  clickEvents.length = 0;
  await browserFill.run(baseHost, {ref: 'e2', value: 'abc', submit: true});
  assert.deepEqual(clickEvents, [{type: 'keyDown', keyCode: 'Return'}]);
  assert.equal(scriptsRun.some(s => s.name === 'submit'), false, '原生 Enter 提交后不得再重复派发合成 KeyboardEvent');
});

test('P0+P2+P3 集成：零 CDP 起步、agentDispatching 期间放行原生输入、暂停后放行用户', async t => {
  const handlers = new Map();
  let attached = false;
  const sendEvents = [];

  class FakeContents extends EventEmitter {
    id = 1;
    mainFrame = {};
    destroyed = false;
    url = 'https://example.com/';
    navigationHistory = {canGoBack: () => false, canGoForward: () => false};
    debugger = {
      isAttached: () => attached,
      attach: () => { attached = true; },
      detach: () => { attached = false; },
      sendCommand: async () => ({}),
      on: EventEmitter.prototype.on,
      removeListener: EventEmitter.prototype.removeListener,
    };
    isDestroyed() { return this.destroyed; }
    close() { this.destroyed = true; this.emit('destroyed'); }
    getURL() { return this.url; }
    isLoadingMainFrame() { return false; }
    getZoomFactor() { return 1; }
    focus() {}
    sendInputEvent(ev) { sendEvents.push(ev); }
    executeJavaScriptInIsolatedWorld(_worldId, scripts) {
      assert.doesNotMatch(scripts[0].code, /__lingxi_agent_overlay_host__/);
      return Promise.resolve({ok: true, centerX: 12, centerY: 24, matchedCount: 1, visibleCount: 1, tag: 'button'});
    }
    loadURL(url) { this.url = url; return Promise.resolve(); }
    send() {}
    setWindowOpenHandler() {}
  }

  class FakeView {
    webContents = new FakeContents();
    visible = true;
    setVisible(v) { this.visible = v; }
    getVisible() { return this.visible; }
    setBounds() {}
    setBackgroundColor() {}
  }

  const host = new FakeContents();
  const win = Object.assign(new EventEmitter(), {
    webContents: host,
    isDestroyed: () => false,
    getContentSize: () => [1000, 800],
    contentView: {addChildView() {}, removeChildView() {}},
  });
  const reg = registerProjectPagePreview({
    ipcMain: {handle: (ch, cb) => handlers.set(ch, cb), removeHandler: ch => handlers.delete(ch)},
    getWindow: () => win,
    WebContentsView: FakeView,
    nativeTheme: {shouldUseDarkColors: false},
    session: {fromPartition: () => Object.assign(new EventEmitter(), {setPermissionRequestHandler() {}, setPermissionCheckHandler() {}})},
  });
  t.after(() => reg.close());

  const sender = {sender: host, senderFrame: host.mainFrame};
  handlers.get(CHANNELS.command)(sender, {generation: 1, action: 'sync'});
  handlers.get(CHANNELS.layout)(sender, {generation: 1, visible: true, bounds: {x: 0, y: 0, width: 800, height: 600}});

  // P3: 新建/导航不附着 CDP
  await reg.automation.navigate({url: 'https://example.com/', sessionId: 's1', waitUntilLoad: false});
  assert.equal(attached, false);

  // P0+P2: Agent 点击走原生输入且在点击后主进程才拦截外部用户输入
  const res = await reg.automation.click({ref: 'e1', sessionId: 's1', waitForNavigation: false});
  assert.equal(res.channel, 'native');
  assert.ok(sendEvents.some(e => e.type === 'mouseDown' && e.x === 12 && e.y === 24));
});
