const test = require('node:test');
const assert = require('node:assert/strict');
const {EventEmitter} = require('node:events');

const {CHANNELS} = require('../electron/project-page/contract.cjs');
const {registerProjectPagePreview} = require('../electron/project-page/index.cjs');

function createCompatHarness() {
  const handlers = new Map();
  const views = [];
  const events = [];
  let contentSize = [1200, 800];
  let setUserAgentCalled = false;
  let requestPermission = null;
  let checkPermission = null;

  class FakeContents extends EventEmitter {
    id = 10;
    mainFrame = {};
    destroyed = false;
    url = '';
    navigationHistory = {canGoBack: () => false, canGoForward: () => false};
    isDestroyed() { return this.destroyed; }
    close() { this.destroyed = true; this.emit('destroyed'); }
    getURL() { return this.url; }
    isLoadingMainFrame() { return false; }
    getZoomFactor() { return 1; }
    loadURL(url) { this.url = url; return Promise.resolve(); }
    send(_channel, payload) { events.push(payload); }
    setWindowOpenHandler() {}
  }

  class FakeView {
    webContents = new FakeContents();
    visible = true;
    bounds = null;
    constructor() {
      this.webContents.id = 100 + views.length;
      views.push(this);
    }
    setVisible(value) { this.visible = value; }
    getVisible() { return this.visible; }
    setBounds(value) { this.bounds = value; }
    setBackgroundColor() {}
  }

  const host = new FakeContents();
  const win = new EventEmitter();
  win.webContents = host;
  win.isDestroyed = () => false;
  win.getContentSize = () => contentSize;
  win.contentView = {addChildView() {}, removeChildView() {}};

  const partition = new EventEmitter();
  partition.getUserAgent = () => 'Mozilla/5.0 LingXi/0.0.30 Chrome/146.0.7680.178 Electron/44.5.1 Safari/537.36';
  partition.setUserAgent = () => { setUserAgentCalled = true; };
  partition.setPermissionRequestHandler = fn => { requestPermission = fn; };
  partition.setPermissionCheckHandler = fn => { checkPermission = fn; };

  const registration = registerProjectPagePreview({
    ipcMain: {
      handle: (channel, cb) => handlers.set(channel, cb),
      removeHandler: channel => handlers.delete(channel),
    },
    getWindow: () => win,
    WebContentsView: FakeView,
    nativeTheme: {shouldUseDarkColors: false},
    session: {fromPartition: () => partition},
  });

  const sender = {sender: host, senderFrame: host.mainFrame};
  const invoke = (action, request = {}) => handlers.get(CHANNELS.command)(sender, {generation: 1, ...request, action});
  const layout = request => handlers.get(CHANNELS.layout)(sender, {generation: 1, ...request});

  return {
    views,
    events,
    win,
    registration,
    invoke,
    layout,
    setContentSize: (w, h) => { contentSize = [w, h]; },
    wasUserAgentModified: () => setUserAgentCalled,
    checkPermission: permission => checkPermission(null, permission),
    requestPermission: permission => {
      let allowed = null;
      requestPermission(null, permission, result => { allowed = result; });
      return allowed;
    },
  };
}

test('预览会话保留默认 User-Agent 且仅放行 fullscreen 权限', t => {
  const h = createCompatHarness();
  t.after(() => h.registration.close());

  h.invoke('sync');
  assert.equal(h.wasUserAgentModified(), false);
  assert.equal(h.checkPermission('fullscreen'), true);
  assert.equal(h.requestPermission('fullscreen'), true);
  for (const denied of ['media', 'geolocation', 'notifications', undefined]) {
    assert.equal(h.checkPermission(denied), false);
    assert.equal(h.requestPermission(denied), false);
  }
});

test('HTML 全屏接管视图尺寸：铺满内容区、抵御面板布局挤压，退出或关标签后恢复', t => {
  const h = createCompatHarness();
  t.after(() => h.registration.close());

  const firstId = h.invoke('create', {url: 'https://live.douyin.com/123'}).data.activeTabId;
  const secondId = h.invoke('create', {url: 'https://example.com/'}).data.activeTabId;
  const firstView = h.views[0];
  const secondView = h.views[1];
  const panelBounds = {x: 500, y: 80, width: 680, height: 700};

  h.layout({visible: true, bounds: panelBounds});
  assert.deepEqual(secondView.bounds, panelBounds);
  assert.equal(firstView.visible, false);

  // 打开书签浮层后进入全屏，应关闭书签、切到全屏标签并铺满窗口内容区
  h.invoke('open-bookmarks', {bookmarks: [{url: 'https://example.com/', title: 'Example'}]});
  firstView.webContents.emit('enter-html-full-screen');
  assert.equal(h.events.some(ev => ev?.type === 'bookmarks-action' && ev.action === 'close'), true);
  assert.deepEqual(firstView.bounds, {x: 0, y: 0, width: 1200, height: 800});
  assert.equal(firstView.visible, true);
  assert.equal(secondView.visible, false);

  // 全屏期间渲染层下发的面板布局不得把全屏视图缩回去
  h.layout({visible: true, bounds: {x: 600, y: 100, width: 400, height: 500}});
  assert.deepEqual(firstView.bounds, {x: 0, y: 0, width: 1200, height: 800});

  // 窗口进入系统全屏/缩放时，全屏视图随最新窗口尺寸更新
  h.setContentSize(1920, 1080);
  h.win.emit('enter-full-screen');
  h.win.emit('resize');
  assert.deepEqual(firstView.bounds, {x: 0, y: 0, width: 1920, height: 1080});

  // 网页退出全屏后按最新面板布局恢复
  firstView.webContents.emit('leave-html-full-screen');
  assert.deepEqual(firstView.bounds, {x: 600, y: 100, width: 400, height: 500});

  // 宿主窗口退出全屏或关闭全屏标签时也必须清理全屏态，避免卡死
  firstView.webContents.emit('enter-html-full-screen');
  assert.deepEqual(firstView.bounds, {x: 0, y: 0, width: 1920, height: 1080});
  h.win.emit('leave-full-screen');
  assert.deepEqual(firstView.bounds, {x: 600, y: 100, width: 400, height: 500});

  firstView.webContents.emit('enter-html-full-screen');
  h.invoke('close-tab', {tabId: firstId});
  assert.equal(secondView.visible, true);
  assert.deepEqual(secondView.bounds, {x: 600, y: 100, width: 400, height: 500});
  assert.notEqual(firstId, secondId);
});
