import test from 'node:test';
import assert from 'node:assert/strict';
import {createRequire} from 'node:module';
import {EventEmitter} from 'node:events';
import {nextTick, ref} from 'vue';
import {useProjectPagePreview, validateProjectPageUrl} from '../src/composables/useProjectPagePreview';
import {useUnifiedPreviewTabs} from '../src/composables/useUnifiedPreviewTabs';
import {openPluginTab, resetPluginTabs} from '../src/plugins/pluginPreviewTabs';
import {t as translate} from '../src/i18n';
import type {ProjectPageState, ProjectPageTab} from '../src/types/projectPagePreview';

const {normalizeTargetOrigin, normalizeTargetUrl, normalizeLayout, DEFAULT_INTERACTIVE_SELECTOR, DEFAULT_CLICK_SELECTOR, buildQueryScript, CHANNELS, PROJECT_PAGE_LOAD_TIMEOUT_MS, VIEW_BG_COLORS} = createRequire(import.meta.url)('../electron/project-page/contract.cjs');
const {registerProjectPagePreview} = createRequire(import.meta.url)('../electron/project-page/index.cjs');
const ADDRESS = 'http://localhost:5173/';
const OTHER_ADDRESS = 'https://example.com/other';
const delay = (ms: number): Promise<void> => new Promise(resolve => setTimeout(resolve, ms));

test('URL 校验：接受回环地址并保留 path / query / hash', () => {
  const withQuery = validateProjectPageUrl('http://localhost:5173/settings/profile?tab=theme#section');
  assert.equal(withQuery.ok, true);
  if (!withQuery.ok) return;
  assert.equal(withQuery.origin, 'http://localhost:5173');
  assert.match(withQuery.url, /\/settings\/profile\?tab=theme#section$/);

  for (const address of ['http://127.0.0.1:8080/', 'http://[::1]:5173/app', 'https://localhost:8443/']) {
    const result = validateProjectPageUrl(address);
    assert.equal(result.ok, true, `${address} 应被接受`);
  }
});

test('URL 校验：拒绝非 http/https 协议', () => {
  for (const address of ['ftp://localhost:21/', 'file:///D:/app/index.html', 'ws://localhost:5173/']) {
    const result = validateProjectPageUrl(address);
    assert.equal(result.ok, false, `${address} 应被拒绝`);
    if (result.ok) return;
    assert.equal(result.reason, 'protocol');
  }
  // 没有 scheme 的写法会被 URL 解析成 scheme 本身，同样必须落到 protocol 分支
  const bare = validateProjectPageUrl('localhost:5173');
  assert.equal(bare.ok, false);
  if (!bare.ok) assert.equal(bare.reason, 'protocol');
});

test('URL 校验：接受远程域名、局域网及 IPv6 地址', () => {
  for (const address of ['https://example.com/docs?q=preview#intro', 'http://example.com:8080/', 'http://192.168.1.10:5173/', 'http://[::2]:5173/']) {
    const result = validateProjectPageUrl(address);
    assert.deepEqual(result, {ok: true, url: address, origin: new URL(address).origin});
    assert.equal(normalizeTargetOrigin(address), new URL(address).origin);
  }
});

test('URL 校验：接受默认端口和显式标准端口', () => {
  for (const address of ['http://localhost/', 'https://127.0.0.1/api', 'https://example.com:443/', 'http://example.com:80/']) {
    const result = validateProjectPageUrl(address);
    const parsed = new URL(address);
    assert.deepEqual(result, {ok: true, url: parsed.href, origin: parsed.origin});
    assert.equal(normalizeTargetOrigin(address), parsed.origin);
  }
});

test('主进程地址校验：远程地址仍拒绝非网页协议、内嵌凭据和畸形地址', () => {
  for (const address of ['file:///D:/app/index.html', 'javascript:alert(1)', 'https://user:secret@example.com/', 'http://', '']) {
    assert.equal(validateProjectPageUrl(address).ok, false);
    assert.throws(() => normalizeTargetOrigin(address));
  }
});

test('URL 校验：拒绝内嵌账号密码、空地址与畸形地址', () => {
  const credential = validateProjectPageUrl('http://user:secret@localhost:5173/');
  assert.equal(credential.ok, false);
  if (!credential.ok) assert.equal(credential.reason, 'credentials');

  const empty = validateProjectPageUrl('   ');
  assert.equal(empty.ok, false);
  if (!empty.ok) assert.equal(empty.reason, 'empty');

  const malformed = validateProjectPageUrl('http://');
  assert.equal(malformed.ok, false);
  if (!malformed.ok) assert.equal(malformed.reason, 'malformed');
});

function createHarness(timeoutMs = 15000, shouldUseDarkColors = false) {
  const handlers = new Map<string, (...args: any[]) => any>();
  const events: ProjectPageState[] = [];
  const views: FakeView[] = [];
  const callbacks = new Set<(state: ProjectPageState) => void>();
  const showWithAgentEvents: any[] = [];
  const pushedLabels: any[] = [];
  let lastBuiltMenu: any = null;
  class FakeMenu {
    constructor(readonly template: any[]) { lastBuiltMenu = this; }
    popup() {}
    static buildFromTemplate(template: any[]) { return new FakeMenu(template); }
  }
  class FakeContents extends EventEmitter {
    id = 1;
    mainFrame = {};
    destroyed = false;
    url = '';
    options: any;
    open: any;
    loads = 0;
    reloads = 0;
    loading = false;
    history: string[] = [];
    index = -1;
    navigationHistory = {
      canGoBack: () => this.index > 0,
      canGoForward: () => this.index < this.history.length - 1,
      goBack: () => { this.index--; this.finish(this.history[this.index]!); },
      goForward: () => { this.index++; this.finish(this.history[this.index]!); },
    };
    isDestroyed() { return this.destroyed; }
    close() { this.destroyed = true; this.emit('destroyed'); }
    getURL() { return this.url; }
    isLoadingMainFrame() { return this.loading; }
    getZoomFactor() { return 2; }
    capturePage() {
      return Promise.resolve({
        toPNG: () => Buffer.from('mock-png-snapshot'),
      });
    }
    executeJavaScript() {
      return Promise.resolve('<html><body><h1>Mock Page</h1></body></html>');
    }
    finish(url: string) {
      this.url = url;
      this.loading = true;
      this.emit('did-start-navigation', {}, url, false, true);
      if (url.endsWith('/hang')) return;
      this.emit('did-navigate', {}, url);
      if (url.endsWith('/fail')) this.emit('did-fail-load', {}, -102, 'ERR_CONNECTION_REFUSED', url, true);
      this.loading = false;
      this.emit('did-finish-load');
      this.emit('did-stop-loading');
    }
    loadURL(url: string, options: unknown) {
      this.loads++; this.options = options;
      this.history.splice(this.index + 1); this.history.push(url); this.index++;
      this.finish(url); return Promise.resolve();
    }
    reload() { this.reloads++; this.finish(this.url); }
    stop() { this.loading = false; this.emit('did-stop-loading'); }
    send(channel: string, payload: any) {
      if (channel === CHANNELS.showWithAgent) showWithAgentEvents.push(payload);
      else { events.push(payload); callbacks.forEach(callback => callback(payload)); }
    }
    setWindowOpenHandler(handler: any) { this.open = handler; }
  }
  class FakeView {
    webContents = new FakeContents();
    visible = true;
    bounds: any;
    constructor(readonly options: any) { views.push(this); }
    setVisible(value: boolean) { this.visible = value; }
    getVisible() { return this.visible; }
    setBounds(value: unknown) { this.bounds = value; }
    setBackgroundColor(value: string) { this.backgroundColor = value; }
  }
  const host = new FakeContents();
  const children: FakeView[] = [];
  const window = {webContents: host, isDestroyed: () => false, getContentSize: () => [1000, 800],
    contentView: {addChildView: (view: FakeView) => children.push(view), removeChildView: (view: FakeView) => children.splice(children.indexOf(view), 1)}};
  const partition = new EventEmitter() as any;
  let requestPermission: any;
  let checkPermission: any;
  partition.setPermissionRequestHandler = (handler: any) => { requestPermission = handler; };
  partition.setPermissionCheckHandler = (handler: any) => { checkPermission = handler; };
  const registration = registerProjectPagePreview({
    ipcMain: {handle: (channel: string, callback: any) => handlers.set(channel, callback), removeHandler: (channel: string) => handlers.delete(channel)},
    getWindow: () => window, WebContentsView: FakeView, timeoutMs, Menu: FakeMenu, nativeTheme: {shouldUseDarkColors},
    session: {fromPartition: (name: string) => { assert.equal(name, 'persist:lingxi-project-pages'); return partition; }},
  });
  const sender = {sender: host, senderFrame: host.mainFrame};
  const invoke = (action: string, request: any = {}, event = sender) => handlers.get(CHANNELS.command)!(event, {generation: 1, ...request, action});
  const layout = (request: any) => handlers.get(CHANNELS.layout)!(sender, {generation: 1, ...request});
  const setLabels = (labels: any, event = sender) => { pushedLabels.push(labels); return handlers.get(CHANNELS.labels)!(event, labels); };
  const bridge = {command: async (request: any) => invoke(request.action, request), layout: async (request: any) => layout(request),
    setLabels: async (labels: any) => setLabels(labels),
    onEvent: (callback: (state: ProjectPageState) => void) => { callbacks.add(callback); return () => { callbacks.delete(callback); }; }};
  return {views, events, children, host, sender, invoke, layout, setLabels, pushedLabels, bridge, registration, partition,
    showWithAgentEvents, getLastBuiltMenu: () => lastBuiltMenu,
    getState: () => events.at(-1)!, checkPermission: () => checkPermission(), requestPermission: (...args: any[]) => requestPermission(...args)};
}

test('主进程创建标签并隔离权限，校验来源和网址，元数据只进入所属标签', t => {
  const h = createHarness(); t.after(() => h.registration.close());
  assert.equal(h.invoke('sync', {}, {...h.sender, senderFrame: {}}).ok, false);
  assert.equal(h.views.length, 0);
  const first = h.invoke('sync').data.activeTabId;
  const second = h.invoke('create', {url: OTHER_ADDRESS}).data.activeTabId;
  assert.notEqual(first, second);
  assert.equal(h.views.length, 2);
  assert.equal(h.checkPermission(), false);
  h.requestPermission(null, 'media', (allowed: boolean) => assert.equal(allowed, false));
  let blocked = false;
  h.partition.emit('will-download', {preventDefault: () => { blocked = true; }});
  assert.equal(blocked, true);
  const preferences = h.views[0]!.options.webPreferences;
  assert.equal(preferences.nodeIntegration, false);
  assert.equal(preferences.contextIsolation, true);
  assert.equal(preferences.sandbox, true);
  assert.equal(preferences.webSecurity, true);
  assert.equal(preferences.preload, undefined);
  assert.equal(h.views[1]!.options.webPreferences.session, preferences.session);
  assert.equal(h.invoke('navigate', {tabId: first, url: 'file:///D:/secret'}).ok, false);
  assert.equal(h.invoke('create', {url: 'https://user:secret@example.com/'}).ok, false);
  for (const eventName of ['will-navigate', 'will-redirect']) {
    blocked = false;
    h.views[0]!.webContents.emit(eventName, {preventDefault: () => { blocked = true; }}, 'file:///D:/secret');
    assert.equal(blocked, true);
  }
  h.views[0]!.webContents.emit('page-title-updated', {}, '后台标签');
  h.views[0]!.webContents.emit('page-favicon-updated', {}, ['file:///secret.png', 'https://example.com/icon.png']);
  assert.equal(h.getState().activeTabId, second);
  assert.equal(h.getState().tabs[0]!.title, '后台标签');
  assert.equal(h.getState().tabs[0]!.favicon, 'https://example.com/icon.png');
  assert.equal(h.getState().tabs[1]!.title, '');
});

test('标签切换保留实例，导航与刷新复用历史，关闭仅释放目标标签', t => {
  const h = createHarness(); t.after(() => h.registration.close());
  const first = h.invoke('create', {url: ADDRESS}).data.activeTabId;
  const firstView = h.views[0]!;
  h.invoke('navigate', {tabId: first, url: OTHER_ADDRESS});
  assert.equal(h.views.length, 1);
  assert.equal(h.getState().tabs[0]!.canGoBack, true);
  h.invoke('back', {tabId: first});
  assert.equal(h.getState().tabs[0]!.url, ADDRESS);
  assert.equal(h.getState().tabs[0]!.canGoForward, true);
  h.invoke('forward', {tabId: first});
  h.invoke('reload', {tabId: first});
  assert.equal(firstView.webContents.reloads, 1);
  assert.equal(firstView.webContents.loads, 2);
  assert.equal(firstView.webContents.history.length, 2);
  assert.equal(firstView.webContents.destroyed, false);
  const second = h.invoke('create', {url: ADDRESS}).data.activeTabId;
  h.layout({visible: true, bounds: {x: 400, y: 100, width: 200, height: 400}});
  assert.equal(firstView.visible, false);
  assert.equal(h.views[1]!.visible, true);
  assert.deepEqual(h.views[1]!.bounds, {x: 800, y: 200, width: 200, height: 600});
  h.invoke('activate', {tabId: first});
  assert.equal(firstView.visible, true);
  assert.equal(h.views[1]!.visible, false);
  h.layout({visible: false, bounds: {x: 0, y: 0, width: 200, height: 300}});
  assert.equal(h.views.every(view => !view.visible), true);
  h.invoke('close-tab', {tabId: second});
  assert.equal(h.views[1]!.webContents.destroyed, true);
  assert.equal(firstView.webContents.destroyed, false);
  const count = h.events.length;
  h.views[1]!.webContents.emit('page-title-updated', {}, '迟到事件');
  assert.equal(h.events.length, count);
  assert.equal(h.invoke('navigate', {tabId: second, url: ADDRESS}).ok, false);
  h.invoke('close-tab', {tabId: first});
  assert.equal(firstView.webContents.destroyed, true);
  assert.equal(h.getState().tabs.length, 0);
  assert.equal(h.getState().activeTabId, '');
});

test('新窗口链接创建前台或后台标签，保留来源、表单数据与原标签', t => {
  const h = createHarness(); t.after(() => h.registration.close());
  const first = h.invoke('create', {url: ADDRESS}).data.activeTabId;
  const contents = h.views[0]!.webContents;
  assert.deepEqual(contents.open({url: OTHER_ADDRESS, disposition: 'foreground-tab'}), {action: 'deny'});
  const second = h.getState().activeTabId;
  assert.notEqual(second, first);
  assert.equal(contents.url, ADDRESS);
  const postBody = {contentType: 'application/x-www-form-urlencoded', data: [{type: 'rawData', bytes: Buffer.from('name=test')}]};
  contents.open({url: 'https://example.com/form', disposition: 'background-tab', postBody, referrer: {url: ADDRESS}});
  assert.equal(h.getState().activeTabId, second);
  assert.equal(h.views.length, 3);
  assert.deepEqual(h.views[2]!.webContents.options.postData, postBody.data);
  assert.match(h.views[2]!.webContents.options.extraHeaders, /application\/x-www-form-urlencoded/);
  contents.open({url: 'javascript:alert(1)'});
  assert.equal(h.views.length, 3);
});

test('超时与失败按标签隔离，停止加载与迟到成功均可结束等待', async t => {
  assert.equal(PROJECT_PAGE_LOAD_TIMEOUT_MS, 15000);
  const h = createHarness(15); t.after(() => h.registration.close());
  const slow = h.invoke('create', {url: 'https://example.com/hang'}).data.activeTabId;
  const other = h.invoke('create', {url: 'https://example.com/fail'}).data.activeTabId;
  await delay(35);
  assert.equal(h.getState().tabs.find(tab => tab.id === slow)!.loadState, 'timeout');
  assert.equal(h.getState().tabs.find(tab => tab.id === other)!.loadState, 'failed');
  h.views[0]!.webContents.emit('did-navigate', {}, 'https://example.com/hang');
  h.views[0]!.webContents.emit('did-finish-load');
  assert.equal(h.getState().tabs[0]!.loadState, 'loaded');
  h.invoke('navigate', {tabId: slow, url: 'https://example.com/hang'});
  h.invoke('stop', {tabId: slow});
  assert.equal(h.getState().tabs[0]!.loadState, 'stopped');
  assert.equal(h.getState().tabs[0]!.isLoading, false);
  h.invoke('navigate', {tabId: other, url: OTHER_ADDRESS});
  assert.equal(h.getState().tabs[1]!.loadState, 'loaded');
});

test('旧错误页的完成与停止事件不能结束尚未提交的新导航', async t => {
  const h = createHarness(15); t.after(() => h.registration.close());
  const id = h.invoke('create', {url: 'https://example.com/fail'}).data.activeTabId;
  h.invoke('navigate', {tabId: id, url: 'https://example.com/hang'});
  const contents = h.views[0]!.webContents;
  contents.emit('did-finish-load');
  contents.emit('did-stop-loading');
  assert.equal(h.getState().tabs[0]!.loadState, 'loading');
  assert.equal(h.getState().tabs[0]!.isLoading, true);
  await delay(35);
  assert.equal(h.getState().tabs[0]!.loadState, 'timeout');
  contents.emit('did-navigate', {}, 'https://example.com/hang');
  contents.loading = false;
  contents.emit('did-finish-load');
  assert.equal(h.getState().tabs[0]!.loadState, 'loaded');
});

test('会话关闭屏蔽旧请求，重新打开及主页面刷新都释放旧实例', t => {
  const h = createHarness(); t.after(() => h.registration.close());
  h.invoke('create', {url: ADDRESS}); h.invoke('create', {url: OTHER_ADDRESS});
  h.invoke('close', {generation: 2});
  assert.equal(h.children.length, 0);
  assert.equal(h.views.every(view => view.webContents.destroyed), true);
  assert.equal(h.invoke('sync', {generation: 1}).ok, false);
  assert.equal(h.invoke('sync', {generation: 2}).ok, false);
  h.invoke('sync', {generation: 3});
  assert.equal(h.invoke('close', {generation: 2}).ok, false);
  assert.equal(h.views[2]!.webContents.destroyed, false);
  h.host.emit('did-start-navigation', {}, 'file:///app/index.html', false, true);
  assert.equal(h.views[2]!.webContents.destroyed, true);
  h.invoke('sync'); h.host.close();
  assert.equal(h.views[3]!.webContents.destroyed, true);
});

test('布局校验拒绝非有限数、负尺寸与非法可见性', () => {
  const valid = {visible: true, bounds: {x: 10.4, y: 20.6, width: 400.2, height: 300.1}};
  assert.deepEqual(normalizeLayout(valid).bounds, {x: 10, y: 21, width: 400, height: 300});
  for (const width of [NaN, Infinity, -1, 100001]) assert.throws(() => normalizeLayout({...valid, bounds: {...valid.bounds, width}}));
  assert.throws(() => normalizeLayout({...valid, visible: 'true'}));
  assert.equal(normalizeTargetUrl('https://example.com/a?q=1#b'), 'https://example.com/a?q=1#b');
});

function installBridge(t: any, bridge: any) {
  const previous = Object.getOwnPropertyDescriptor(globalThis, 'window');
  Object.defineProperty(globalThis, 'window', {configurable: true, value: {electronAPI: {projectPage: bridge}}});
  t.after(() => { if (previous) Object.defineProperty(globalThis, 'window', previous); else Reflect.deleteProperty(globalThis, 'window'); });
}

test('前端创建预览时会话把当前语言的右键菜单文案推给主进程', async t => {
  const h = createHarness(); t.after(() => h.registration.close()); installBridge(t, h.bridge);
  const preview = useProjectPagePreview(); t.after(() => preview.close());
  await delay(0);
  assert.equal(h.pushedLabels.length, 1);
  assert.deepEqual(h.pushedLabels[0], {
    showWithAgent: translate('projectPagePreview.showWithAgent'),
    showWithAgentWithSelection: translate('projectPagePreview.menuShowWithAgentSelection'),
    back: translate('projectPagePreview.back'),
    forward: translate('projectPagePreview.forward'),
    reload: translate('projectPagePreview.reload'),
  });
});

test('前端按权威快照渲染标签，草稿独立，旧版本和旧会话回执失效', async t => {
  const h = createHarness(); t.after(() => h.registration.close()); installBridge(t, h.bridge);
  const preview = useProjectPagePreview(); t.after(() => preview.close());
  preview.openAddress(ADDRESS);
  await delay(0);
  const first = preview.activeTabId.value;
  assert.equal(first, h.getState().activeTabId);
  assert.equal(preview.committedUrl.value, ADDRESS);
  preview.updateAddress('https://editing.example/');
  preview.createTab(); await delay(0);
  const second = preview.activeTabId.value;
  preview.openAddress(OTHER_ADDRESS); await delay(0);
  assert.equal(preview.tabs.value.length, 2);
  preview.activateTab(first); await delay(0);
  assert.equal(preview.addressInput.value, 'https://editing.example/');
  const stale = {...h.getState(), revision: h.getState().revision - 1, activeTabId: second};
  preview.applyState(stale);
  assert.equal(preview.activeTabId.value, first);
  const closedState = h.getState();
  preview.close(); preview.openAddress(); await delay(0);
  preview.applyState(closedState);
  assert.equal(preview.tabs.value.length, 1);
  assert.notEqual(preview.activeTabId.value, first);
});

test('书签打开新页面不往当前标签写草稿，切回原标签地址栏不会被串页', async t => {
  const h = createHarness(); t.after(() => h.registration.close()); installBridge(t, h.bridge);
  const preview = useProjectPagePreview(); t.after(() => preview.close());
  preview.openAddress(ADDRESS); await delay(0);
  const first = preview.activeTabId.value;
  preview.openAddress(OTHER_ADDRESS, {reuseTab: false}); await delay(0);
  assert.notEqual(preview.activeTabId.value, first);
  preview.activateTab(first); await delay(0);
  assert.equal(preview.addressInput.value, ADDRESS);
});

test('收起面板保留主进程会话：不换代、不销毁标签，重开原样恢复', async t => {
  const h = createHarness(); t.after(() => h.registration.close()); installBridge(t, h.bridge);
  const preview = useProjectPagePreview(); t.after(() => preview.close());
  preview.openAddress(ADDRESS); await delay(0);
  const generation = preview.generation.value;
  const first = preview.activeTabId.value;
  preview.createTab(); await delay(0);
  preview.openAddress(OTHER_ADDRESS); await delay(0);
  assert.equal(preview.tabs.value.length, 2);
  preview.hide();
  // 收起只影响可见性：前端快照与主进程实例都必须活着。
  assert.equal(preview.open.value, false);
  assert.equal(preview.tabs.value.length, 2);
  assert.equal(preview.activeTabId.value, h.getState().activeTabId);
  assert.equal(h.views.filter(view => view.webContents.destroyed).length, 0);
  preview.openAddress(); await delay(0);
  assert.equal(preview.generation.value, generation);
  assert.equal(preview.tabs.value.length, 2);
  assert.equal(preview.tabs.value.some(tab => tab.id === first), true);
  assert.equal(h.views.filter(view => view.webContents.destroyed).length, 0);
});

test('close 销毁会话后重开换代并重建标签，旧实例不再复用', async t => {
  const h = createHarness(); t.after(() => h.registration.close()); installBridge(t, h.bridge);
  const preview = useProjectPagePreview(); t.after(() => preview.close());
  preview.openAddress(ADDRESS); await delay(0);
  const generation = preview.generation.value;
  const first = preview.activeTabId.value;
  preview.close();
  assert.deepEqual(preview.tabs.value, []);
  assert.equal(h.views[0]!.webContents.destroyed, true);
  preview.openAddress(); await delay(0);
  assert.ok(preview.generation.value > generation);
  assert.equal(preview.tabs.value.length, 1);
  assert.notEqual(preview.activeTabId.value, first);
  assert.equal(preview.tabs.value[0]!.url, '');
});

test('隐藏通知不覆盖最后一次真实位置，重开按原位恢复', async t => {
  const calls: any[] = [];
  const bridge = {onEvent: () => () => {},
    command: async () => ({ok: true, data: {generation: 1, revision: 1, activeTabId: '', tabs: []}}),
    layout: async (request: any) => { calls.push(request); return {ok: true, data: {applied: true}}; }};
  installBridge(t, bridge);
  const preview = useProjectPagePreview(); t.after(() => preview.close());
  preview.openAddress(); await delay(0);
  const bounds = {x: 700, y: 170, width: 500, height: 560};
  preview.updateLayout({visible: true, bounds}); await delay(0);
  // 卸载 / 收起常带全 0 尺寸，不能让它把最后位置抹掉（否则重开只能靠下一帧重新量尺寸）。
  preview.updateLayout({visible: false, bounds: {x: 0, y: 0, width: 0, height: 0}}); await delay(0);
  preview.hide(); await delay(0);
  calls.length = 0;
  preview.openAddress(); await delay(0);
  assert.deepEqual(calls.find(call => call.visible)?.bounds, bounds);
});

test('收起后隐藏布局仍透传，可见布局只在打开时透传', async t => {
  const calls: any[] = [];
  const bridge = {onEvent: () => () => {},
    command: async () => ({ok: true, data: {generation: 1, revision: 1, activeTabId: '', tabs: []}}),
    layout: async (request: any) => { calls.push(request); return {ok: true, data: {applied: true}}; }};
  installBridge(t, bridge);
  const preview = useProjectPagePreview(); t.after(() => preview.close());
  preview.openAddress(); await delay(0);
  calls.length = 0;
  preview.updateLayout({visible: true, bounds: {x: 1, y: 2, width: 3, height: 4}}); await delay(0);
  assert.equal(calls.length, 1);
  preview.hide(); await delay(0);
  assert.equal(calls.at(-1).visible, false);
  calls.length = 0;
  preview.updateLayout({visible: false, bounds: {x: 1, y: 2, width: 3, height: 4}}); await delay(0);
  assert.deepEqual(calls.map(call => call.visible), [false]);
  preview.updateLayout({visible: true, bounds: {x: 1, y: 2, width: 3, height: 4}}); await delay(0);
  assert.deepEqual(calls.map(call => call.visible), [false]);
});

test('前端不构造临时标签，通道失败可见，后台导航不覆盖编辑内容', async t => {
  let listener: (state: ProjectPageState) => void = () => {};
  let resolveRequest: (result: unknown) => void = () => {};
  const calls: any[] = [];
  const bridge = {onEvent: (callback: any) => { listener = callback; return () => {}; },
    command: (request: any) => { calls.push(request); return new Promise(resolve => { resolveRequest = resolve; }); },
    layout: async () => ({ok: true, data: {applied: true}})};
  installBridge(t, bridge);
  const preview = useProjectPagePreview(); t.after(() => preview.close());
  preview.openAddress();
  assert.deepEqual(preview.tabs.value, []);
  assert.equal(preview.activeTabId.value, '');
  assert.equal(calls[0].action, 'sync');
  preview.updateAddress('https://pending.example/');
  resolveRequest({ok: false, error: '网页标签创建失败'}); await delay(0);
  assert.match(preview.addressError.value, /创建失败/);
  const tab: ProjectPageTab = {id: 'native-tab', url: '', title: '', favicon: '', loadState: 'idle', isLoading: false,
    errorCode: 0, errorDescription: '', canGoBack: false, canGoForward: false};
  listener({generation: preview.generation.value, revision: 1, activeTabId: tab.id, tabs: [tab]});
  assert.equal(preview.addressInput.value, 'https://pending.example/');
  preview.updateAddress('https://draft.example/');
  listener({generation: preview.generation.value, revision: 2, activeTabId: tab.id, tabs: [{...tab, url: OTHER_ADDRESS}]});
  assert.equal(preview.committedUrl.value, OTHER_ADDRESS);
  assert.equal(preview.addressInput.value, 'https://draft.example/');
});

test('内置浏览器右键菜单包含「分析」，触发后捕获截图并通过 IPC 发送', async t => {
  const h = createHarness(); t.after(() => h.registration.close());
  h.invoke('sync');
  const tabId = h.invoke('navigate', {url: ADDRESS}).data.activeTabId;
  assert.ok(tabId);
  const view = h.views[0]!;
  assert.ok(view);

  // 1. 没有语言推送时走中文兜底，且必须是单语言文案：不能出现「分析 (Analyze ...)」这种中英混排
  view.webContents.emit('context-menu', {}, {selectionText: ''});
  const menu1 = h.getLastBuiltMenu();
  assert.ok(menu1);
  assert.equal(menu1.template[0].label, '分析');
  assert.deepEqual(menu1.template.slice(2).map((item: any) => item.label), ['后退', '前进', '重新加载']);
  // 专有名词 Agent 保留英文，但中文文案里不能再塞一整套英文短语（旧实现是「中文 (English)」）
  for (const item of [menu1.template[0], ...menu1.template.slice(2)]) {
    assert.doesNotMatch(item.label, /[（(]/, `中文菜单项不能夹英文短语：${item.label}`);
  }

  // 2. 渲染层推送英文文案后，同一菜单整体切英文
  const labels = {showWithAgent: 'Analyze this page with Agent', showWithAgentWithSelection: 'Analyze selection and page with Agent',
    back: 'Back', forward: 'Forward', reload: 'Reload'};
  assert.equal(h.setLabels(labels).ok, true);
  view.webContents.emit('context-menu', {}, {selectionText: '  表单校验逻辑  '});
  const menu2 = h.getLastBuiltMenu();
  assert.ok(menu2);
  assert.equal(menu2.template[0].label, 'Analyze selection and page with Agent');
  for (const item of [menu2.template[0], ...menu2.template.slice(2)]) {
    assert.doesNotMatch(item.label, /[\u4e00-\u9fff]/, `英文菜单项不能夹中文：${item.label}`);
  }

  // 3. 点击「分析」项
  await menu2.template[0].click();
  assert.equal(h.showWithAgentEvents.length, 1);
  const event = h.showWithAgentEvents[0];
  assert.equal(event.tabId, tabId);
  assert.equal(event.url, ADDRESS);
  assert.equal(event.selectionText, '表单校验逻辑');
  assert.equal(event.imageBuffer.toString(), 'mock-png-snapshot');
  assert.equal(event.html, '<html><body><h1>Mock Page</h1></body></html>');
});

test('右键菜单文案只接受来自主窗口主框架的推送，非法值退回兜底', t => {
  const h = createHarness(); t.after(() => h.registration.close());
  h.invoke('sync');
  const view = h.views[0]!;
  assert.equal(h.setLabels({back: 'Back'}, {...h.sender, senderFrame: {}}).ok, false);
  assert.equal(h.setLabels({back: 'Back', forward: '', reload: 'x'.repeat(201)}).ok, true);
  view.webContents.emit('context-menu', {}, {selectionText: ''});
  const menu = h.getLastBuiltMenu();
  assert.equal(menu.template[2].label, 'Back');
  assert.equal(menu.template[3].label, '前进');
  assert.equal(menu.template[4].label, '重新加载');
});

test('指令调用 show-with-agent 同样触发截图并发送 IPC 事件', async t => {
  const h = createHarness(); t.after(() => h.registration.close());
  h.invoke('sync');
  const tabId = h.invoke('navigate', {url: OTHER_ADDRESS}).data.activeTabId;

  const result = await h.invoke('show-with-agent', {tabId, selectionText: '头部导航'});
  assert.equal(result.ok, true);
  assert.equal(result.data.selectionText, '头部导航');
  assert.equal(result.data.url, OTHER_ADDRESS);
  assert.equal(result.data.imageBuffer.toString(), 'mock-png-snapshot');
  assert.equal(result.data.html, '<html><body><h1>Mock Page</h1></body></html>');
  assert.equal(h.showWithAgentEvents.length, 1);
  assert.equal(h.showWithAgentEvents[0].selectionText, '头部导航');
});


test('原生视图底色跟随明暗主题并在切换主题时同步更新已有标签', t => {
  const h = createHarness(15000, true); t.after(() => h.registration.close());
  h.invoke('sync');
  assert.equal(h.views[0]!.backgroundColor, VIEW_BG_COLORS.dark);
  h.registration.setTheme(false);
  assert.equal(h.views[0]!.backgroundColor, VIEW_BG_COLORS.light);
  h.registration.setTheme(true);
  assert.equal(h.views[0]!.backgroundColor, VIEW_BG_COLORS.dark);
});

test('发起导航及新开前台标签时在 loadURL 前先落定非零视口与可见性，避免首屏读到 0x0', t => {
  const h = createHarness(15000, true); t.after(() => h.registration.close());
  h.invoke('sync');
  h.layout({visible: true, bounds: {x: 10, y: 20, width: 300, height: 400}});
  const view = h.views[0]!;
  let boundsAtLoad: any;
  let visibleAtLoad: boolean | undefined;
  const origLoadURL = view.webContents.loadURL.bind(view.webContents);
  view.webContents.loadURL = (url: string, options: unknown) => {
    boundsAtLoad = view.bounds;
    visibleAtLoad = view.visible;
    return origLoadURL(url, options);
  };
  h.invoke('navigate', {url: `${ADDRESS}hang`});
  assert.deepEqual(boundsAtLoad, {x: 20, y: 40, width: 600, height: 760});
  assert.equal(visibleAtLoad, true);
  assert.equal(view.visible, true);

  // 新开前台标签页时同样必须在 loadURL 前可见且具备非零 bounds
  view.webContents.open({url: OTHER_ADDRESS, disposition: 'foreground-tab', referrer: ADDRESS});
  const popupView = h.views[1]!;
  assert.equal(popupView.visible, true);
  assert.deepEqual(popupView.bounds, {x: 20, y: 40, width: 600, height: 760});
});

test('Agent 仅在自己打开的标签产生持久蓝色光晕，用户可手动关闭，操作时保持宿主忙碌态且不往页面注入 DOM 浮层', async t => {
  const h = createHarness(15000, true); t.after(() => h.registration.close());
  h.invoke('sync');
  h.layout({visible: true, bounds: {x: 0, y: 0, width: 400, height: 300}});

  // 1. 用户自己打开的标签：被 Agent 操作时不开启持久光晕，且全程不往目标页注入 DOM 遮罩
  h.invoke('navigate', {url: ADDRESS});
  const userView = h.views[0]!;
  const executedScripts: string[] = [];
  const patchExec = (view: typeof userView) => {
    const orig = view.webContents.executeJavaScript.bind(view.webContents);
    view.webContents.executeJavaScript = async (script: string, userGesture?: boolean) => {
      executedScripts.push(script);
      if (script.includes('document.querySelectorAll')) {
        return {ok: true, matchedCount: 1, visibleCount: 1, tag: 'button', id: 'ok', className: 'btn', text: 'OK'};
      }
      return orig(script, userGesture);
    };
    view.webContents.capturePage = async () => ({
      getSize: () => ({width: 800, height: 600}),
      resize: () => ({getSize: () => ({width: 800, height: 600}), toPNG: () => Buffer.from('png')}),
      toPNG: () => Buffer.from('png'),
    });
  };
  patchExec(userView);

  await h.registration.automation.click({selector: '.btn'});
  assert.equal(
    executedScripts.some(s => s.includes('__lingxi_agent_overlay_host__') || s.includes('__lingxiAgentInputGuardInstalled')),
    false,
    '不得向目标页注入 DOM 遮罩或全局键鼠守卫',
  );
  const stateAfterUserClick = await h.registration.automation.listTabs();
  assert.equal(stateAfterUserClick.tabs[0]!.agentGlowActive, false);
  assert.equal(stateAfterUserClick.tabs[0]!.agentBusy, true);

  // 2. Agent 自己新建的标签：开启持久光晕
  executedScripts.length = 0;
  const navPromise = h.registration.automation.navigate({url: OTHER_ADDRESS, newTab: true, waitUntilLoad: false});
  await Promise.resolve();
  const agentView = h.views[1]!;
  patchExec(agentView);
  const navRes = await navPromise;
  const stateAfterAgentOpen = await h.registration.automation.listTabs();
  const agentTab = stateAfterAgentOpen.tabs.find((tab: ProjectPageTab) => tab.id === navRes.tabId)!;
  assert.equal(agentTab.agentGlowActive, true);

  // 3. 截图本身干净，无需再向页面注入遮罩显隐脚本
  executedScripts.length = 0;
  await h.registration.automation.screenshot({tabId: navRes.tabId, saveToTemp: false});
  assert.equal(executedScripts.some(s => s.includes('__lingxi_agent_overlay_host__')), false);

  // 4. 用户手动关闭光晕
  const dismissed = h.invoke('dismiss-agent-glow', {tabId: navRes.tabId});
  assert.equal(dismissed.ok, true);
  const afterDismiss = dismissed.data.tabs.find((tab: ProjectPageTab) => tab.id === navRes.tabId)!;
  assert.equal(afterDismiss.agentGlowActive, false);
});

test('Agent browser_fill 优先走原生 insertText 与 sendInputEvent，失焦未写入时兜底 CDP Input.insertText', async t => {
  const h = createHarness(15000, true); t.after(() => h.registration.close());
  h.invoke('sync');
  h.layout({visible: true, bounds: {x: 0, y: 0, width: 400, height: 300}});
  // 有地址的标签才会被摆成可见：原生 Enter 只在视图可见时派发，空白页永远走 CDP 分支
  h.invoke('navigate', {url: 'http://localhost:5173/form'});
  const view = h.views[0] as unknown as {
    webContents: {
      executeJavaScript: (script: string, userGesture?: boolean) => Promise<unknown>;
      focus?: () => void;
      insertText?: (text: string) => Promise<void>;
      sendInputEvent?: (event: Record<string, unknown>) => void;
      debugger?: {
        isAttached: () => boolean;
        attach: (version?: string) => void;
        detach: () => void;
        sendCommand: (method: string, params?: Record<string, unknown>) => Promise<unknown>;
      };
    };
  };

  let insertedByNative = '';
  const inputEvents: Array<Record<string, unknown>> = [];
  let focusCalls = 0;
  let valueLen = 0;
  view.webContents.focus = () => {
    focusCalls += 1;
  };
  view.webContents.insertText = async (text: string) => {
    insertedByNative += text;
    valueLen = text.length;
  };
  view.webContents.sendInputEvent = event => {
    inputEvents.push(event);
  };
  view.webContents.executeJavaScript = async script => {
    if (script.includes('__lingxi_agent_overlay_host__')) return undefined;
    if (script.includes('isEmptyBefore')) return {ok: true, handled: false, isEmptyBefore: true};
    if (script.includes('valueLength')) return {ok: true, tag: 'textarea', id: '', className: '', valueLength: valueLen};
    return undefined;
  };

  const filled = await h.registration.automation.fill({selector: 'textarea', value: 'hello', submit: true});
  assert.equal(focusCalls, 1);
  assert.equal(insertedByNative, 'hello');
  assert.equal(filled.valueLength, 5);
  assert.deepEqual(
    inputEvents.map(e => `${e.type}:${e.keyCode}`),
    ['keyDown:Return', 'char:Return', 'keyUp:Return'],
  );

  // 失焦/隐藏导致 insertText 未落盘（valueLength === 0）时，必须触发 CDP Input.insertText 兜底并清理临时 attach。
  let attached = false;
  let cdpText = '';
  let detached = false;
  valueLen = 0;
  view.webContents.insertText = async () => {
    // 模拟视图失焦被 Chromium 忽略
  };
  view.webContents.debugger = {
    isAttached: () => attached,
    attach: () => {
      attached = true;
    },
    detach: () => {
      attached = false;
      detached = true;
    },
    sendCommand: async (method, params) => {
      if (method === 'Input.insertText') {
        cdpText = String(params?.text ?? '');
        valueLen = cdpText.length;
      }
      return {};
    },
  };
  const fallbackFilled = await h.registration.automation.fill({selector: 'textarea', value: 'world'});
  assert.equal(cdpText, 'world');
  assert.equal(fallbackFilled.valueLength, 5);
  assert.equal(detached, true);
});

test('Agent browser_query 覆盖常见交互角色与状态字段，并按上限生成脚本', async t => {
  for (const token of ['[role="tab"]', '[role="menuitem"]', '[role="option"]', '[role="checkbox"]', '[role="switch"]', 'summary']) {
    assert.ok(DEFAULT_INTERACTIVE_SELECTOR.includes(token), `默认查询选择器缺少 ${token}`);
    assert.ok(DEFAULT_CLICK_SELECTOR.includes(token), `默认点击选择器缺少 ${token}`);
  }
  const script = buildQueryScript({maxItems: 25});
  assert.ok(script.includes('selectorHint'));
  assert.ok(script.includes('inViewport'));
  assert.ok(script.includes('resolveLabel'));
  assert.ok(script.includes('resolveValue'));

  const h = createHarness(15000, true); t.after(() => h.registration.close());
  h.invoke('sync');
  h.layout({visible: true, bounds: {x: 0, y: 0, width: 400, height: 300}});
  const view = h.views[0] as unknown as {
    webContents: {
      executeJavaScript: (script: string, userGesture?: boolean) => Promise<unknown>;
    };
  };
  let capturedScript = '';
  view.webContents.executeJavaScript = async expr => {
    if (expr.includes('__lingxi_agent_overlay_host__')) return undefined;
    capturedScript = expr;
    return {
      url: ADDRESS,
      title: 'Test',
      totalMatched: 2,
      visibleCount: 2,
      elements: [{index: 0, tag: 'button', role: '', inViewport: true, selectorHint: '#submit'}],
      textExcerpt: 'Test',
    };
  };
  const res = await h.registration.automation.query({limit: 150});
  assert.ok(capturedScript.includes('"maxItems":100'));
  assert.equal(res.visibleCount, 2);
  assert.equal(res.elements[0].selectorHint, '#submit');
});

test('Agent browser_click 支持 hoverOnly 参数触发 mouseMove 悬停而不点击', async t => {
  const h = createHarness(15000, true); t.after(() => h.registration.close());
  h.invoke('sync');
  h.layout({visible: true, bounds: {x: 0, y: 0, width: 400, height: 300}});
  const view = h.views[0]! as unknown as {
    webContents: {
      sendInputEvent?: (event: Record<string, unknown>) => void;
      executeJavaScript: (script: string, userGesture?: boolean) => Promise<unknown>;
    };
  };
  const inputEvents: Array<Record<string, unknown>> = [];
  let executedHoverScript = '';
  view.webContents.sendInputEvent = event => {
    inputEvents.push(event);
  };
  view.webContents.executeJavaScript = async script => {
    if (script.includes('__lingxi_agent_overlay_host__')) return undefined;
    // 点击后还会跑一次快照查询，这里只记点击脚本本身
    if (script.includes('"hoverOnly"')) executedHoverScript = script;
    return {
      ok: true,
      hoverOnly: true,
      centerX: 120,
      centerY: 60,
      matchedCount: 1,
      visibleCount: 1,
      tag: 'div',
      id: 'menu',
      className: 'nav-item',
      text: '产品',
    };
  };
  const hovered = await h.registration.automation.click({selector: '.nav-item', hoverOnly: true});
  assert.equal(hovered.hoverOnly, true);
  assert.ok(executedHoverScript.includes('"hoverOnly":true'));
  assert.deepEqual(inputEvents, [{type: 'mouseMove', x: 120, y: 60}]);
});

function buildFakePngBase64(width: number, height: number): string {
  const buf = Buffer.alloc(24);
  Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]).copy(buf, 0);
  buf.writeUInt32BE(13, 8);
  buf.write('IHDR', 12, 'ascii');
  buf.writeUInt32BE(width, 16);
  buf.writeUInt32BE(height, 20);
  return buf.toString('base64');
}

test('Agent browser_screenshot 默认通过 CDP 覆写标准桌面视口截图而不受窄预览框影响，且支持 fullPage、viewportWidth=0 与异常回退', async t => {
  const h = createHarness(15000, true); t.after(() => h.registration.close());
  h.invoke('sync');
  h.layout({visible: true, bounds: {x: 0, y: 0, width: 420, height: 320}});
  const view = h.views[0]! as unknown as {
    bounds: {x: number; y: number; width: number; height: number};
    webContents: {
      capturePage: () => Promise<{getSize: () => {width: number; height: number}; resize: (opts: {width: number}) => unknown; toPNG: () => Buffer}>;
      debugger?: {
        isAttached: () => boolean;
        attach: (version?: string) => void;
        detach: () => void;
        sendCommand: (method: string, params?: Record<string, unknown>) => Promise<unknown>;
      };
    };
  };

  let attached = false;
  let capturePageCalls = 0;
  const cdpCalls: Array<{method: string; params?: Record<string, unknown>}> = [];
  let shouldFailCdp = false;

  view.webContents.capturePage = async () => {
    capturePageCalls += 1;
    const img = {
      getSize: () => ({width: 420, height: 320}),
      resize: () => img,
      toPNG: () => Buffer.from(buildFakePngBase64(420, 320), 'base64'),
    };
    return img;
  };
  view.webContents.debugger = {
    isAttached: () => attached,
    attach: () => { attached = true; },
    detach: () => { attached = false; },
    sendCommand: async (method, params) => {
      cdpCalls.push({method, params});
      if (shouldFailCdp && method === 'Page.captureScreenshot') {
        throw new Error('CDP failed');
      }
      if (method === 'Page.captureScreenshot') {
        return {data: buildFakePngBase64(1280, 800)};
      }
      return {};
    },
  };

  // 1. 默认截图：预览框仅 420x320，CDP 应临时覆写 1280x800 视口并清理，默认输出 jpeg 80，且不改变实际 view.bounds
  const boundsBefore = {...view.bounds};
  const desktopShot = await h.registration.automation.screenshot({saveToTemp: false});
  assert.equal(desktopShot.width, 1280);
  assert.equal(desktopShot.height, 800);
  assert.equal(desktopShot.format, 'jpeg');
  assert.equal(desktopShot.images[0].mimeType, 'image/jpeg');
  assert.equal(capturePageCalls, 0);
  assert.equal(attached, false);
  assert.deepEqual(view.bounds, boundsBefore);
  assert.deepEqual(
    cdpCalls.map(c => c.method),
    ['Emulation.setDeviceMetricsOverride', 'Page.captureScreenshot', 'Emulation.clearDeviceMetricsOverride'],
  );
  assert.deepEqual(cdpCalls[0]!.params, {width: 1280, height: 800, deviceScaleFactor: 1, mobile: false});
  assert.deepEqual(cdpCalls[1]!.params, {format: 'jpeg', quality: 80});

  // 2. fullPage=true 与自定义视口 + 显式 format='png'：应传 captureBeyondViewport: true 且 format='png'
  cdpCalls.length = 0;
  const fullPng = await h.registration.automation.screenshot({
    saveToTemp: false,
    viewportWidth: 1440,
    viewportHeight: 900,
    fullPage: true,
    format: 'png',
  });
  assert.equal(fullPng.format, 'png');
  assert.equal(fullPng.images[0].mimeType, 'image/png');
  assert.deepEqual(cdpCalls[0]!.params, {width: 1440, height: 900, deviceScaleFactor: 1, mobile: false});
  assert.deepEqual(cdpCalls[1]!.params, {format: 'png', captureBeyondViewport: true});

  // 2.5 面板收起（offstage 1280x800）截默认 1280x800 时跳过冗余 setDeviceMetricsOverride；savePath 以 .png 结尾自动推导格式
  cdpCalls.length = 0;
  h.layout({visible: false, bounds: {x: 0, y: 0, width: 420, height: 320}});
  const os = await import('node:os');
  const path = await import('node:path');
  const fs = await import('node:fs');
  const pngTarget = path.join(os.tmpdir(), `lingxi-shot-test-${Date.now()}.png`);
  try {
    const offstageShot = await h.registration.automation.screenshot({savePath: pngTarget});
    assert.equal(offstageShot.format, 'png');
    assert.deepEqual(cdpCalls.map(c => c.method), ['Page.captureScreenshot']);
    assert.deepEqual(cdpCalls[0]!.params, {format: 'png'});
  } finally {
    fs.rmSync(pngTarget, {force: true});
  }
  h.layout({visible: true, bounds: {x: 0, y: 0, width: 420, height: 320}});

  // 3. viewportWidth=0 时保留当前预览框视口，直接走 capturePage
  cdpCalls.length = 0;
  const panelShot = await h.registration.automation.screenshot({saveToTemp: false, viewportWidth: 0});
  assert.equal(cdpCalls.length, 0);
  assert.equal(capturePageCalls, 1);
  assert.equal(panelShot.width, 420);
  assert.equal(panelShot.height, 320);

  // 4. CDP 截图失败时自动清理 override 并回退到 capturePage
  cdpCalls.length = 0;
  shouldFailCdp = true;
  const fallbackShot = await h.registration.automation.screenshot({saveToTemp: false});
  assert.equal(attached, false);
  assert.ok(cdpCalls.some(c => c.method === 'Emulation.clearDeviceMetricsOverride'));
  assert.equal(capturePageCalls, 2);
  assert.equal(fallbackShot.width, 420);
});

test('Agent 调试原语：console 日志捕获与过滤、ref 定位、evaluate 求值与 pressKey 按键', async t => {
  const h = createHarness(15000, true); t.after(() => h.registration.close());
  h.invoke('sync');
  h.layout({visible: true, bounds: {x: 0, y: 0, width: 800, height: 600}});
  h.invoke('navigate', {url: 'http://localhost:5173/app'});

  const view = h.views[0]! as unknown as {
    webContents: {
      emit: (event: string, ...args: unknown[]) => boolean;
      executeJavaScript: (code: string) => Promise<unknown>;
      sendInputEvent?: (ev: Record<string, unknown>) => void;
    };
  };
  // 1. console-message 事件（兼容 Electron 新对象签名与旧参数签名）
  view.webContents.emit('console-message', {level: 3, message: 'TypeError: boom', lineNumber: 42, sourceId: 'app.js'});
  view.webContents.emit('console-message', {}, 1, 'boot ok', 10, 'main.js');

  const errLogs = await h.registration.automation.console({level: 'error'});
  assert.equal(errLogs.totalCount, 1);
  assert.equal(errLogs.entries[0].message, 'TypeError: boom');
  assert.equal(errLogs.entries[0].line, 42);

  const allLogs = await h.registration.automation.console({clear: true});
  assert.equal(allLogs.totalCount, 2);
  const afterClear = await h.registration.automation.console({});
  assert.equal(afterClear.totalCount, 0);

  // 2. buildQueryScript 使用隔离世界 WeakRef ref 映射，不向目标页写 data-lx-ref 属性
  const queryScript = buildQueryScript({maxItems: 10});
  assert.match(queryScript, /lxBindRef/);
  assert.doesNotMatch(queryScript, /data-lx-ref/);
  assert.match(queryScript, /ref:\s*refId/);

  // 3. click/fill 使用 ref 时走 lxResolveRef 内存定位；evaluate 无 new Function，pressKey 正常执行
  const executedScripts: string[] = [];
  const inputEvents: Array<Record<string, unknown>> = [];
  view.webContents.executeJavaScript = async (code: string) => {
    executedScripts.push(code);
    if (code.includes('valueType')) {
      return {ok: true, valueType: 'number', json: '42', truncated: false, url: 'http://localhost:5173/app', title: 'App'};
    }
    return {ok: true, tag: 'button', id: 'btn', className: '', text: 'Go', centerX: 10, centerY: 10, matchedCount: 1, visibleCount: 1, currentUrl: 'http://localhost:5173/app', currentTitle: 'App'};
  };
  view.webContents.sendInputEvent = (ev: Record<string, unknown>) => {
    inputEvents.push(ev);
  };

  await h.registration.automation.click({ref: 'e3'});
  assert.ok(executedScripts.some(s => s.includes('lxResolveRef') && s.includes('"e3"') && !s.includes('data-lx-ref')));

  const evalRes = await h.registration.automation.evaluate({expression: '21 * 2'});
  assert.equal(evalRes.ok, true);
  assert.equal(evalRes.value, 42);
  assert.ok(executedScripts.some(s => s.includes('21 * 2') && !s.includes('new Function')));

  const keyRes = await h.registration.automation.pressKey({key: 'Enter', modifiers: ['control']});
  assert.equal(keyRes.ok, true);
  assert.ok(inputEvents.some(ev => ev.type === 'keyDown' && ev.keyCode === 'Return'));
});

test('P2 人工接管与零 DOM 侵入：pause-agent 挂起后续自动化操作，resume-agent 立即放行，click 不注入高亮 DOM', async t => {
  const h = createHarness(15000, true); t.after(() => h.registration.close());
  h.invoke('sync');
  h.layout({visible: true, bounds: {x: 0, y: 0, width: 800, height: 600}});
  h.invoke('navigate', {url: 'http://localhost:5173/login'});

  const view = h.views[0]! as unknown as {
    webContents: {
      executeJavaScript: (code: string) => Promise<unknown>;
    };
  };
  const executedScripts: string[] = [];
  view.webContents.executeJavaScript = async (code: string) => {
    executedScripts.push(code);
    return {ok: true, tag: 'button', id: 'login', className: '', text: '登录', centerX: 20, centerY: 20, matchedCount: 1, visibleCount: 1, currentUrl: 'http://localhost:5173/login', currentTitle: 'Login'};
  };

  // 1. 人工接管暂停 Agent
  const pausedSnap = h.invoke('pause-agent') as {ok: boolean; data?: {tabs: Array<{agentPaused?: boolean}>}};
  assert.equal(pausedSnap.ok, true);
  assert.equal(pausedSnap.data?.tabs[0]?.agentPaused, true);

  let clickResolved = false;
  const clickPromise = h.registration.automation.click({selector: '#login'}).then(res => {
    clickResolved = true;
    return res;
  });

  await new Promise(resolve => setTimeout(resolve, 40));
  assert.equal(clickResolved, false, '人工接管暂停期间自动化动作必须挂起等待');

  // 2. 交还 AI 后立即放行且不再向目标页注入 data-lx-agent-flash 高亮框
  const resumedSnap = h.invoke('resume-agent') as {ok: boolean; data?: {tabs: Array<{agentPaused?: boolean}>}};
  assert.equal(resumedSnap.ok, true);
  assert.equal(resumedSnap.data?.tabs[0]?.agentPaused, false);

  const clickRes = await clickPromise;
  assert.equal(clickRes.ok, true);
  assert.equal(clickResolved, true);
  assert.equal(executedScripts.some(s => s.includes('data-lx-agent-flash')), false);
});

test('Agent browser_network 捕获请求/响应头与响应体预览，并支持按 id 分段查询 browser_network_detail', async t => {
  class FakeDebugger extends EventEmitter {
    attached = false;
    isAttached() { return this.attached; }
    attach() { this.attached = true; }
    detach() { this.attached = false; }
    async sendCommand(method: string) {
      if (method === 'Network.getResponseBody') {
        return {
          body: '{"message":"' + 'A'.repeat(400) + '","end":true}',
          base64Encoded: false,
        };
      }
      return {};
    }
  }
  const dbg = new FakeDebugger();
  const fakeContents = new EventEmitter() as EventEmitter & Record<string, any>;
  Object.assign(fakeContents, {
    id: 101,
    debugger: dbg,
    isDestroyed: () => false,
    close: () => undefined,
    getURL: () => 'http://localhost:5173/app',
    isLoadingMainFrame: () => false,
    loadURL: async () => {
      fakeContents.emit('did-navigate', {}, 'http://localhost:5173/app');
      fakeContents.emit('did-finish-load');
    },
    setWindowOpenHandler: () => undefined,
    navigationHistory: {canGoBack: () => false, canGoForward: () => false},
  });
  class FakeNetworkView {
    webContents = fakeContents;
    setVisible() {}
    setBounds() {}
    setBackgroundColor() {}
  }
  const fakeWebContents = Object.assign(new EventEmitter(), {
    send() {},
    isDestroyed: () => false,
    getZoomFactor: () => 1,
  });
  const fakeWindow = {
    isDestroyed: () => false,
    once: () => undefined,
    getContentSize: () => [1280, 800],
    contentView: {addChildView() {}, removeChildView() {}},
    webContents: fakeWebContents,
  };
  const handlers = new Map<string, (...args: any[]) => any>();
  const reg = registerProjectPagePreview({
    ipcMain: {
      handle: (ch: string, fn: (...args: any[]) => any) => handlers.set(ch, fn),
      removeHandler: (ch: string) => handlers.delete(ch),
      on: () => undefined,
      removeListener: () => undefined,
    },
    getWindow: () => fakeWindow,
    WebContentsView: FakeNetworkView,
    session: {
      fromPartition: () => ({
        setPermissionRequestHandler: () => undefined,
        setPermissionCheckHandler: () => undefined,
        on: () => undefined,
        webRequest: {onBeforeRequest: () => undefined, onCompleted: () => undefined, onErrorOccurred: () => undefined},
      }),
    },
  });
  t.after(() => reg.close());

  await reg.automation.navigate({url: 'http://localhost:5173/app'});
  // 默认建标签走零 CDP 的 webRequest 通道，不提前挂载调试器
  assert.equal(dbg.attached, false);

  // 按需开启响应体抓包后才附着 CDP，完成后也可随时关闭恢复零 CDP 状态
  const enabledRes = await reg.automation.network({captureBodies: true});
  assert.equal(enabledRes.cdpNetworkEnabled, true);
  assert.equal(dbg.attached, true);

  dbg.emit('message', {}, 'Network.requestWillBeSent', {
    requestId: 'cdp-1',
    type: 'Fetch',
    request: {
      method: 'POST',
      url: 'http://localhost:5173/api/generate',
      headers: {'Content-Type': 'application/json', 'X-Pow-Token': 'abc123'},
      postData: '{"prompt":"hello"}',
    },
  });
  dbg.emit('message', {}, 'Network.responseReceived', {
    requestId: 'cdp-1',
    response: {
      status: 200,
      mimeType: 'application/json',
      headers: {'Content-Type': 'application/json; charset=utf-8', 'X-Request-Id': 'srv-9'},
    },
  });
  dbg.emit('message', {}, 'Network.loadingFinished', {requestId: 'cdp-1'});

  const list = await reg.automation.network({urlContains: '/api/generate'});
  assert.equal(list.entries.length, 1);
  const entry = list.entries[0]!;
  assert.equal(entry.id, 'req-1');
  assert.equal(entry.contentType, 'application/json; charset=utf-8');
  assert.equal(entry.requestHeaders['x-pow-token'], 'abc123');
  assert.equal(entry.responseHeaders['x-request-id'], 'srv-9');
  assert.equal(entry.bodyTruncated, true);
  assert.equal(entry.bodyLength, 425);
  assert.equal(entry.bodyPreview.length, 300);

  const detail = await reg.automation.networkDetail({requestId: 'req-1', offset: 300, maxLength: 200});
  assert.equal(detail.id, 'req-1');
  assert.equal(detail.requestBody, '{"prompt":"hello"}');
  assert.equal(detail.responseBody, 'A'.repeat(112) + '","end":true}');
  assert.equal(detail.totalBodyLength, 425);
  assert.equal(detail.offset, 300);
  assert.equal(detail.truncated, false);
  assert.equal(detail.base64Encoded, false);

  const disabledRes = await reg.automation.network({captureBodies: false});
  assert.equal(disabledRes.cdpNetworkEnabled, false);
  assert.equal(dbg.attached, false);

  await assert.rejects(
    () => reg.automation.networkDetail({requestId: 'req-999'}),
    /未找到请求记录/,
  );
});

test('open-bookmarks 创建顶层浮层并响应点击与关闭，不隐藏原生网页视图', async t => {
  const h = createHarness(); t.after(() => h.registration.close());
  h.invoke('sync');
  h.invoke('navigate', {url: OTHER_ADDRESS});

  const opened = h.invoke('open-bookmarks', {
    anchor: {right: 1200, top: 88},
    bookmarks: [
      {url: OTHER_ADDRESS, title: '示例页'},
      {url: 'https://example.org', title: '第二页'},
    ],
    labels: {title: '收藏标签', emptyText: '暂无', removeLabel: '移除 {name}'},
    isDark: false,
  });
  assert.equal(opened.ok, true);
  assert.equal(h.children.length, 2);
  const overlay = h.views[1]! as unknown as { visible: boolean; webContents: typeof h.views[0]['webContents'] };
  assert.equal(overlay.visible, true);
  assert.ok(overlay.webContents.getURL().startsWith('data:text/html'));
  const lightHtml = decodeURIComponent(overlay.webContents.getURL().replace(/^data:text\/html;charset=utf-8,/, ''));
  assert.match(lightHtml, /<meta name="color-scheme" content="light">/);
  assert.match(lightHtml, /color-scheme:light;/);
  assert.match(lightHtml, /scrollbar-width:thin;/);
  assert.match(lightHtml, /scrollbar-color:var\(--scrollbar-thumb\) var\(--scrollbar-track\)/);
  const lightThumbMatch = lightHtml.match(/--scrollbar-thumb:([^;]+);/);
  assert.ok(lightThumbMatch?.[1]);

  let prevented = false;
  overlay.webContents.emit('will-navigate', {preventDefault: () => { prevented = true; }}, 'lingxi-bookmark://open?i=0');
  assert.equal(prevented, true);
  assert.equal(h.children.length, 1);
  assert.deepEqual(h.events.at(-1), {
    type: 'bookmarks-action',
    generation: 1,
    action: 'open',
    url: OTHER_ADDRESS,
  });

  h.invoke('open-bookmarks', {
    anchor: {right: 1200, top: 88},
    bookmarks: [{url: OTHER_ADDRESS, title: '示例页'}],
    labels: {title: '收藏标签', emptyText: '暂无', removeLabel: '移除 {name}'},
    isDark: true,
  });
  assert.equal(h.children.length, 2);
  const darkOverlay = h.views[2]! as unknown as { webContents: typeof h.views[0]['webContents'] };
  const darkHtml = decodeURIComponent(darkOverlay.webContents.getURL().replace(/^data:text\/html;charset=utf-8,/, ''));
  assert.match(darkHtml, /<meta name="color-scheme" content="dark">/);
  assert.match(darkHtml, /color-scheme:dark;/);
  assert.match(darkHtml, /scrollbar-width:thin;/);
  assert.match(darkHtml, /scrollbar-color:var\(--scrollbar-thumb\) var\(--scrollbar-track\)/);
  const darkThumbMatch = darkHtml.match(/--scrollbar-thumb:([^;]+);/);
  assert.ok(darkThumbMatch?.[1]);
  assert.notEqual(darkThumbMatch[1], lightThumbMatch[1]);
  const closed = h.invoke('close-bookmarks');
  assert.equal(closed.ok, true);
  assert.equal(h.children.length, 1);
});

test('会话隔离：agent 开 tab 自动绑定 sessionId，后续 MCP 工具统一校验 sessionId 一致性', async t => {
  const h = createHarness(15000, true); t.after(() => h.registration.close());
  h.invoke('sync');
  h.layout({visible: true, bounds: {x: 0, y: 0, width: 800, height: 600}});

  // 会话 A 导航自动绑定 ownerSessionId='session-A'
  const navA = await h.registration.automation.navigate({
    url: 'http://localhost:5173/a',
    sessionId: 'session-A',
    waitUntilLoad: false,
  });
  assert.ok(navA.tabId);

  // 会话 B 导航（未传 tabId）不会复用会话 A 的标签，而是自动新开绑定到 session-B
  const navB = await h.registration.automation.navigate({
    url: 'http://localhost:5173/b',
    sessionId: 'session-B',
    waitUntilLoad: false,
  });
  assert.ok(navB.tabId);
  assert.notEqual(navB.tabId, navA.tabId);

  // 会话 B 在 browser_tabs(list) 中看不到会话 A 的标签
  const listB = await h.registration.automation.listTabs({sessionId: 'session-B'});
  assert.ok(listB.tabs.some((tab: {id: string}) => tab.id === navB.tabId));
  assert.ok(!listB.tabs.some((tab: {id: string}) => tab.id === navA.tabId));

  // 会话 B 试图越权截图/点击/关闭会话 A 的 tabId 必须被拒绝
  await assert.rejects(
    () => h.registration.automation.screenshot({tabId: navA.tabId, sessionId: 'session-B'}),
    /会话隔离拒绝/,
  );
  await assert.rejects(
    () => h.registration.automation.click({tabId: navA.tabId, x: 10, y: 10, sessionId: 'session-B'}),
    /会话隔离拒绝/,
  );
  await assert.rejects(
    () => h.registration.automation.closeTab({tabId: navA.tabId, sessionId: 'session-B'}),
    /会话隔离拒绝/,
  );

  // 缺失 sessionId 访问已绑定的标签同样被拒绝
  await assert.rejects(
    () => h.registration.automation.screenshot({tabId: navA.tabId}),
    /会话隔离拒绝/,
  );

  // 会话 A 携带一致的 sessionId 可正常截图
  const viewA = h.views[0]! as unknown as {
    webContents: {
      capturePage: () => Promise<{getSize: () => {width: number; height: number}; toPNG: () => Buffer}>;
    };
  };
  viewA.webContents.capturePage = async () => ({
    getSize: () => ({width: 800, height: 600}),
    toPNG: () => Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]),
  });
  const shotA = await h.registration.automation.screenshot({tabId: navA.tabId, sessionId: 'session-A'});
  assert.equal(shotA.tabId, navA.tabId);
  assert.ok(shotA.images.length === 1);
});

test('人工接管门禁：AI 接管期间在主进程拦截键鼠输入而不注入页面脚本，点击 pause-agent 后解除', async t => {
  const h = createHarness(15000, true); t.after(() => h.registration.close());
  h.invoke('sync');
  h.layout({visible: true, bounds: {x: 0, y: 0, width: 800, height: 600}});

  const nav = await h.registration.automation.navigate({
    url: 'http://localhost:5173/agent',
    sessionId: 'session-lock',
    waitUntilLoad: false,
  });
  const view = h.views[0]! as unknown as {
    webContents: EventEmitter & {
      executeJavaScript: (code: string) => Promise<unknown>;
    };
  };
  const executedScripts: string[] = [];
  view.webContents.executeJavaScript = async (code: string) => {
    executedScripts.push(code);
    return undefined;
  };

  // Agent 完成一次操作后（未点击人工接管），主进程 before-input-event / before-mouse-event 应拦截用户输入
  await h.registration.automation.wait({ms: 10, tabId: nav.tabId, sessionId: 'session-lock'});
  assert.equal(
    executedScripts.some(s => s.includes('__lingxi_agent_overlay_host__') || s.includes('__lingxiAgentInputGuardInstalled')),
    false,
  );

  let keyBlocked = false;
  let mouseBlocked = false;
  view.webContents.emit('before-input-event', {preventDefault: () => { keyBlocked = true; }}, {key: 'a'});
  view.webContents.emit('before-mouse-event', {preventDefault: () => { mouseBlocked = true; }}, {type: 'mouseDown'});
  assert.equal(keyBlocked, true, '未点击人工接管时必须在主进程拦截键盘事件');
  assert.equal(mouseBlocked, true, '未点击人工接管时必须在主进程拦截鼠标事件');

  // 用户手动点击「人工接管」后，主进程拦截解除
  h.invoke('pause-agent', {tabId: nav.tabId});
  keyBlocked = false;
  mouseBlocked = false;
  view.webContents.emit('before-input-event', {preventDefault: () => { keyBlocked = true; }}, {key: 'a'});
  view.webContents.emit('before-mouse-event', {preventDefault: () => { mouseBlocked = true; }}, {type: 'mouseDown'});
  assert.equal(keyBlocked, false, '点击人工接管后必须放行键盘事件');
  assert.equal(mouseBlocked, false, '点击人工接管后必须放行鼠标事件');
});

test('超时回归：空白新标签页 executeJavaScript 挂起时不阻塞 navigate，且可见坐标点击优先走原生 sendInputEvent', async t => {
  const h = createHarness(15000, true); t.after(() => h.registration.close());
  h.invoke('sync');
  h.layout({visible: true, bounds: {x: 0, y: 0, width: 800, height: 600}});

  const view = h.views[0]! as unknown as {
    webContents: {
      executeJavaScript: (code: string) => Promise<unknown>;
      sendInputEvent?: (ev: Record<string, unknown>) => void;
    };
  };
  // 模拟空白新标签页 executeJavaScript 永不 resolve
  view.webContents.executeJavaScript = () => new Promise(() => {});
  const inputEvents: Array<Record<string, unknown>> = [];
  view.webContents.sendInputEvent = ev => inputEvents.push(ev);

  const navRes = await Promise.race([
    h.registration.automation.navigate({url: 'http://localhost:5173/ready', sessionId: 's-timeout', waitUntilLoad: false}),
    new Promise((_, reject) => setTimeout(() => reject(new Error('navigate 超时')), 500)),
  ]) as {tabId: string; url: string};
  assert.equal(navRes.url, 'http://localhost:5173/ready');

  // 面板可见时坐标点击优先走原生 sendInputEvent（不触发 CDP debugger）
  const clickRes = await h.registration.automation.click({
    tabId: navRes.tabId,
    x: 150,
    y: 220,
    waitForNavigation: false,
    sessionId: 's-timeout',
  });
  assert.equal(clickRes.ok, true);
  assert.equal(clickRes.channel, 'native');
  assert.ok(inputEvents.some(ev => ev.type === 'mouseDown' && ev.x === 150 && ev.y === 220));
});

test('SPA 页内导航快速结算、新开子标签继承会话并回报 openedTabId', async t => {
  const h = createHarness(15000, true); t.after(() => h.registration.close());
  h.invoke('sync');
  h.layout({visible: true, bounds: {x: 0, y: 0, width: 800, height: 600}});

  const nav = await h.registration.automation.navigate({
    url: 'http://localhost:5173/spa',
    sessionId: 's-spa',
    waitUntilLoad: false,
  });
  const parentView = h.views[0]! as unknown as {
    webContents: EventEmitter & {
      url: string;
      executeJavaScript: (code: string) => Promise<unknown>;
      sendInputEvent?: (ev: Record<string, unknown>) => void;
      open?: (details: Record<string, unknown>) => unknown;
    };
  };

  // 1. SPA inPlace 导航：不得等待 5000ms 超时
  parentView.webContents.sendInputEvent = ev => {
    if (ev.type === 'mouseUp') {
      parentView.webContents.url = 'http://localhost:5173/spa#/detail';
      parentView.webContents.emit('did-start-navigation', {}, 'http://localhost:5173/spa#/detail', true, true);
      parentView.webContents.emit('did-navigate-in-page', {}, 'http://localhost:5173/spa#/detail', true);
    }
  };
  parentView.webContents.executeJavaScript = async code => {
    if (code.includes('defaultSelector')) {
      return {
        url: parentView.webContents.url,
        title: 'SPA Detail',
        totalMatched: 1,
        visibleCount: 1,
        elements: [{ref: 'e1', tag: 'button', inViewport: true, text: '详情'}],
        textExcerpt: 'Detail',
        truncated: false,
      };
    }
    return {ok: true, centerX: 30, centerY: 40, matchedCount: 1, visibleCount: 1, tag: 'a', currentUrl: parentView.webContents.url, currentTitle: 'SPA'};
  };

  const startedAt = Date.now();
  const spaClick = await h.registration.automation.click({selector: '.spa-link', sessionId: 's-spa'});
  const elapsed = Date.now() - startedAt;
  assert.equal(spaClick.navigated, true);
  assert.equal(spaClick.inPlace, true);
  assert.ok(elapsed < 1000, `SPA 页内导航不应卡满 5s，实际耗时 ${elapsed}ms`);
  assert.ok(spaClick.snapshot && spaClick.snapshot.elements[0].ref === 'e1');

  // 2. 点击触发 target="_blank" 新开标签：新标签必须继承 ownerSessionId 并回报 openedTabId
  parentView.webContents.sendInputEvent = ev => {
    if (ev.type === 'mouseUp') {
      parentView.webContents.open?.({url: 'https://example.com/child', disposition: 'foreground-tab'});
    }
  };
  const popupClick = await h.registration.automation.click({selector: '.ext-link', sessionId: 's-spa'});
  assert.equal(popupClick.navigated, true);
  assert.ok(popupClick.openedTabId);
  assert.notEqual(popupClick.openedTabId, nav.tabId);
  assert.equal(popupClick.openedUrl, 'https://example.com/child');

  // 其他会话不能操作该新开子标签（证明已继承 ownerSessionId）
  await assert.rejects(
    () => h.registration.automation.click({tabId: popupClick.openedTabId, x: 5, y: 5, sessionId: 'other-session'}),
    /会话隔离拒绝/,
  );
  // 同会话可以正常列出并操作该子标签
  const tabsForSpa = await h.registration.automation.listTabs({sessionId: 's-spa'});
  assert.ok(tabsForSpa.tabs.some((tab: {id: string}) => tab.id === popupClick.openedTabId));
});

test('offstage 填表直走 CDP、ref 失效回传 REF_STALE、navigate/scroll/batch 附带紧凑快照与 CDP 会话复用', async t => {
  const h = createHarness(15000, true); t.after(() => h.registration.close());
  h.invoke('sync');
  // 收起面板，进入 offstage 模式
  h.layout({visible: false, bounds: {x: 0, y: 0, width: 400, height: 300}});

  const navRes = await h.registration.automation.navigate({
    url: 'http://localhost:5173/offstage',
    sessionId: 's-off',
    waitUntilLoad: true,
  });
  assert.equal(navRes.url, 'http://localhost:5173/offstage');

  const view = h.views[0]! as unknown as {
    webContents: EventEmitter & {
      executeJavaScript: (code: string) => Promise<unknown>;
      insertText?: (text: string) => Promise<void>;
      focus?: () => void;
      debugger?: {
        isAttached: () => boolean;
        attach: () => void;
        detach: () => void;
        sendCommand: (method: string, params?: Record<string, unknown>) => Promise<unknown>;
      };
    };
  };

  let nativeInsertCalls = 0;
  let fillReadCalls = 0;
  let attachCount = 0;
  let detachCount = 0;
  let attached = false;
  const cdpCommands: Array<{method: string; params?: Record<string, unknown>}> = [];

  view.webContents.focus = () => {};
  view.webContents.insertText = async () => { nativeInsertCalls += 1; };
  view.webContents.debugger = {
    isAttached: () => attached,
    attach: () => { attached = true; attachCount += 1; },
    detach: () => { attached = false; detachCount += 1; },
    sendCommand: async (method, params) => {
      cdpCommands.push({method, params});
      return {};
    },
  };
  view.webContents.executeJavaScript = async code => {
    if (code.includes('browser_fill 的页面侧预处理')) return {ok: true, handled: false, isEmptyBefore: true, valueLengthBefore: 0};
    if (code.includes('browser_fill 的页面侧回读')) {
      fillReadCalls += 1;
      return {ok: true, tag: 'input', id: 'q', className: '', valueLength: 5};
    }
    if (code.includes('browser_query 的页面侧实现')) {
      return {
        url: 'https://example.com/offstage',
        title: 'Offstage',
        totalMatched: 1,
        visibleCount: 1,
        elements: [{ref: 'e1', tag: 'input', inViewport: true}],
        textExcerpt: 'Hello',
        truncated: false,
      };
    }
    if (code.includes('browser_scroll 的页面侧实现')) {
      return {ok: true, scrollTop: 300, scrollHeight: 1200, clientHeight: 800, atBottom: false, url: 'http://localhost:5173/offstage', title: 'Offstage'};
    }
    if (code.includes('读取当前焦点元素摘要')) {
      return {tag: 'INPUT', id: 'q', isEditable: true, valueLength: 5};
    }
    return {ok: false, staleRef: true, error: 'ref e99 已失效'};
  };

  // 1. offstage fill 直走 CDP，不触发无效 native insertText，且只回读一次
  const filled = await h.registration.automation.fill({selector: '#q', value: 'hello', sessionId: 's-off'});
  assert.equal(filled.valueLength, 5);
  assert.equal(nativeInsertCalls, 0);
  assert.equal(fillReadCalls, 1);
  assert.ok(cdpCommands.some(c => c.method === 'Input.insertText' && c.params?.text === 'hello'));

  // 2. REF_STALE 错误码透传（click / fill / pressKey）
  const staleErr = await h.registration.automation.click({ref: 'e99', sessionId: 's-off'}).catch(e => e);
  assert.equal(staleErr.code, 'REF_STALE');
  const stalePressErr = await h.registration.automation.pressKey({key: 'Enter', ref: 'e99', sessionId: 's-off'}).catch(e => e);
  assert.equal(stalePressErr.code, 'REF_STALE');

  // 3. scroll 支持 returnSnapshot: true
  const scrolled = await h.registration.automation.scroll({direction: 'down', returnSnapshot: true, sessionId: 's-off'});
  assert.equal(scrolled.scrollTop, 300);
  assert.equal(scrolled.snapshot?.elements[0]?.ref, 'e1');

  // 4. browser_batch 与 browser_type 复用单次 CDP attach/detach
  attachCount = 0;
  detachCount = 0;
  cdpCommands.length = 0;
  const batchRes = await h.registration.automation.batch({
    sessionId: 's-off',
    defaultDelayMs: 0,
    snapshotAtEnd: true,
    actions: [
      {tool: 'browser_type', args: {text: 'abc', delayMs: 1}},
      {tool: 'browser_press_key', args: {key: 'Enter'}},
    ],
  });
  assert.equal(batchRes.ok, true);
  assert.equal(attachCount, 1, 'offstage batch 内多步连续 CDP 操作只能 attach 一次');
  assert.equal(detachCount, 1);
  assert.equal(batchRes.snapshot?.elements[0]?.ref, 'e1');
  assert.equal(attached, false);
});

test('browser_query 默认精简输出并包含滚动位置，includeDetails 开启完整字段；browser_wait 走 MutationObserver 观察路径', async () => {
  const vm = await import('node:vm');
  const req = createRequire(import.meta.url);
  const {buildPageScript} = req('../electron/mcp/page-scripts.cjs');
  const waitTool = req('../electron/mcp/tools/browser-wait.cjs');

  // 1. 真实运行 query.js 验证精简字段与 scroll 元数据
  const makeEl = (tag: string, props: Record<string, unknown> = {}) => ({
    tagName: tag.toUpperCase(),
    nodeType: 1,
    id: props.id || '',
    className: props.className || '',
    disabled: Boolean(props.disabled),
    value: props.value ?? '',
    innerText: props.text || '',
    textContent: props.text || '',
    labels: [],
    parentElement: null,
    getAttribute: (name: string) => (props.attrs as Record<string, string> | undefined)?.[name] ?? null,
    hasAttribute: (name: string) => Boolean((props.attrs as Record<string, string> | undefined)?.[name]),
    getBoundingClientRect: () => ({left: 10, top: 20, right: 110, bottom: 50, width: 100, height: 30}),
  });
  const btn = makeEl('button', {id: 'save', className: 'px-4 py-2 bg-blue-500 text-white', text: '保存'});
  const sandbox = {
    window: {
      innerWidth: 1280,
      innerHeight: 800,
      scrollY: 0,
      location: {href: 'https://example.com/list'},
      getComputedStyle: () => ({display: 'inline-block', visibility: 'visible', opacity: '1'}),
    },
    document: {
      title: 'List',
      documentElement: {clientWidth: 1280, clientHeight: 800, scrollTop: 120, scrollHeight: 2000},
      scrollingElement: {scrollTop: 120, scrollHeight: 2000, clientHeight: 800},
      body: {innerText: 'Header text body content'},
      getElementById: (id: string) => (id === 'save' ? btn : null),
      querySelectorAll: (sel: string) => (sel === '#save' ? [btn] : [btn]),
    },
    WeakRef,
  };
  const compactScript = buildPageScript('query', {
    customSelector: '',
    maxItems: 60,
    defaultSelector: 'button',
    includeDetails: false,
  });
  const compactRes = JSON.parse(JSON.stringify(await vm.runInNewContext(compactScript, sandbox)));
  assert.equal(compactRes.elements[0].ref, 'e1');
  assert.equal(compactRes.elements[0].className, undefined, '默认精简模式不应输出冗长 className');
  assert.equal(compactRes.elements[0].role, undefined, '空字段不应序列化');
  assert.deepEqual(compactRes.scroll, {y: 120, height: 2000, viewportHeight: 800, atBottom: false});

  const detailScript = buildPageScript('query', {
    customSelector: '',
    maxItems: 60,
    defaultSelector: 'button',
    includeDetails: true,
  });
  const detailRes = JSON.parse(JSON.stringify(await vm.runInNewContext(detailScript, sandbox)));
  assert.equal(detailRes.elements[0].className, 'px-4 py-2 bg-blue-500 text-white');
  assert.equal(detailRes.elements[0].index, 0);

  // 2. browser_wait 在支持 supportsObserveWait 的 host 上走 wait-observe，并在导航打断后自动续接
  let observeCalls = 0;
  const fakeTab = {id: 't1', url: 'https://example.com/loading', title: 'Loading'};
  const observeHost = {
    supportsObserveWait: true,
    acquireState: async () => ({}),
    resolveTab: () => fakeTab,
    withAgentControl: async (_tab: unknown, fn: () => Promise<unknown>) => fn(),
    sleep: async () => undefined,
    runScript: async (_tab: unknown, name: string) => {
      assert.equal(name, 'wait-observe');
      observeCalls += 1;
      if (observeCalls === 1) throw new Error('Execution context was destroyed');
      return {matched: true, url: 'https://example.com/done', title: 'Done'};
    },
  };
  const waitRes = await waitTool.run(observeHost, {selector: '.ready', timeoutMs: 5000});
  assert.equal(waitRes.ok, true);
  assert.equal(observeCalls, 2);
  assert.equal(waitRes.url, 'https://example.com/done');
});

test('browser_query 的 ref 跨 query 稳定：老元素不换号、新元素发新号、号段不回填', async () => {
  const vm = await import('node:vm');

  // 假 DOM 元素；isConnected 由用例显式驱驶，用来模拟离场与留场
  const makeEl = (id: string) => ({
    tagName: 'BUTTON',
    nodeType: 1,
    isConnected: true,
    id,
    className: '',
    disabled: false,
    value: '',
    innerText: '',
    textContent: '',
    labels: [],
    parentElement: null,
    getAttribute: () => null,
    hasAttribute: () => false,
    getBoundingClientRect: () => ({left: 10, top: 20, right: 110, bottom: 50, width: 100, height: 30}),
  });
  const save = makeEl('save');
  const cancel = makeEl('cancel');
  const retry = makeEl('retry');
  let nodes: unknown[] = [save, cancel];
  const sandbox = {
    window: {
      innerWidth: 1280,
      innerHeight: 800,
      scrollY: 0,
      location: {href: 'https://example.com/list'},
      getComputedStyle: () => ({display: 'inline-block', visibility: 'visible', opacity: '1'}),
    },
    document: {
      title: 'List',
      documentElement: {clientWidth: 1280, clientHeight: 800, scrollTop: 0, scrollHeight: 800},
      scrollingElement: {scrollTop: 0, scrollHeight: 800, clientHeight: 800},
      body: {innerText: 'body text'},
      getElementById: () => null,
      querySelectorAll: () => nodes,
    },
    WeakRef,
  };
  // 同一个 sandbox 反复跑 = 同一个文档内反复 query（隔离世界状态保留）
  const queryRefs = async (): Promise<string[]> => {
    const script = buildQueryScript({maxItems: 60});
    const res = JSON.parse(JSON.stringify(await vm.runInNewContext(script, sandbox)));
    return (res.elements as Array<{ref: string}>).map(item => item.ref);
  };

  assert.deepEqual(await queryRefs(), ['e1', 'e2'], '首次 query 按出现顺序发号');
  assert.deepEqual(await queryRefs(), ['e1', 'e2'], '同一批元素再查一次不得换号');

  // save 离场：cancel 仍叫 e2，save 的号被回收且不被回填
  save.isConnected = false;
  nodes = [cancel];
  assert.deepEqual(await queryRefs(), ['e2']);
  const store = vm.runInNewContext('__lx_isolated_refs__', sandbox) as {
    byRef: Map<string, WeakRef<object>>;
    byElement: WeakMap<object, string>;
    nextNumber: number;
  };
  assert.equal(store.byRef.has('e1'), false, '离场元素的 ref 应被回收');
  assert.equal(store.nextNumber, 3, '回收不释放号段');

  // 新来的 retry 排在前面，也只能拿从未用过的新号，不得抢 cancel 的 e2 或 save 的 e1
  nodes = [retry, cancel];
  assert.deepEqual(await queryRefs(), ['e3', 'e2']);
  assert.equal(store.byRef.has('e1'), false, '旧号不得被新元素顶替');
  assert.equal(store.byElement.get(retry), 'e3');
  assert.equal(store.byRef.get('e2')?.deref(), cancel, 'e2 仍指向 cancel');
});

test('动作后的增量快照只报新增、变化与离场的元素，不重复上报未变元素和整页文本', async () => {
  const vm = await import('node:vm');
  const req = createRequire(import.meta.url);
  const {buildPageScript} = req('../electron/mcp/page-scripts.cjs');

  const makeEl = (id: string, attrs: Record<string, string>) => ({
    tagName: 'BUTTON',
    nodeType: 1,
    isConnected: true,
    id,
    className: '',
    disabled: false,
    value: '',
    innerText: '',
    textContent: '',
    labels: [],
    parentElement: null,
    getAttribute: (name: string) => attrs[name] ?? null,
    hasAttribute: (name: string) => name in attrs,
    getBoundingClientRect: () => ({left: 10, top: 20, right: 110, bottom: 50, width: 100, height: 30}),
  });
  const saveAttrs: Record<string, string> = {};
  const cancelAttrs: Record<string, string> = {};
  const save = makeEl('save', saveAttrs);
  const cancel = makeEl('cancel', cancelAttrs);
  let nodes: unknown[] = [save, cancel];
  const sandbox = {
    window: {
      innerWidth: 1280,
      innerHeight: 800,
      scrollY: 0,
      location: {href: 'https://example.com/list'},
      getComputedStyle: () => ({display: 'inline-block', visibility: 'visible', opacity: '1'}),
    },
    document: {
      title: 'List',
      documentElement: {clientWidth: 1280, clientHeight: 800, scrollTop: 0, scrollHeight: 800},
      scrollingElement: {scrollTop: 0, scrollHeight: 800, clientHeight: 800},
      body: {innerText: 'body text'},
      getElementById: () => null,
      querySelectorAll: () => nodes,
    },
    WeakRef,
  };
  const snapshot = async (changedOnly: boolean) => {
    const script = buildPageScript('query', {
      customSelector: '',
      maxItems: 60,
      defaultSelector: 'button',
      includeDetails: false,
      changedOnly,
    });
    return JSON.parse(JSON.stringify(await vm.runInNewContext(script, sandbox))) as {
      elements: Array<{ref: string; expanded?: boolean}>;
      removedRefs?: string[];
      textExcerpt?: string;
      changedOnly?: boolean;
    };
  };

  const full = await snapshot(false);
  assert.deepEqual(full.elements.map(item => item.ref), ['e1', 'e2']);
  assert.equal(typeof full.textExcerpt, 'string', '完整快照仍带整页文本');

  // 页面没动：增量快照什么都不报，也不再附整页文本
  const quiet = await snapshot(true);
  assert.deepEqual(quiet.elements, []);
  assert.equal(quiet.changedOnly, true);
  assert.equal(quiet.textExcerpt, undefined);

  // 新元素出现：只报新的那条
  const retry = makeEl('retry', {});
  nodes = [save, cancel, retry];
  assert.deepEqual((await snapshot(true)).elements.map(item => item.ref), ['e3']);

  // 状态变化：只报变了的那条
  cancelAttrs['aria-expanded'] = 'true';
  const changed = await snapshot(true);
  assert.deepEqual(changed.elements.map(item => item.ref), ['e2']);
  assert.equal(changed.elements[0].expanded, true);

  // 离场：通报一次，下一次不再重复
  save.isConnected = false;
  nodes = [cancel, retry];
  const removed = await snapshot(true);
  assert.deepEqual(removed.removedRefs, ['e1']);
  assert.equal(removed.elements.length, 0);
  assert.equal((await snapshot(true)).removedRefs, undefined);
});

test('端到端协同：主进程与统一标签页组合删除空白页、复建及关闭最后标签同步清空', async t => {
  const h = createHarness(); t.after(() => h.registration.close());
  installBridge(t, h.bridge);
  resetPluginTabs();
  const preview = useProjectPagePreview();
  t.after(() => {
    resetPluginTabs();
    preview.close();
  });

  const host = useUnifiedPreviewTabs({
    fileTabs: ref([]),
    activeFileId: ref(''),
    filePreviewOpen: ref(false),
    openFilePreview: () => undefined,
    closeFileTab: () => undefined,
    pagePreview: preview,
    t: key => key,
  });

  openPluginTab('lingxi-terminal', {id: 'shell', title: '终端'});
  await nextTick();
  host.createNewTab();
  await delay(0);
  await nextTick();

  const firstPageId = preview.activeTabId.value;
  assert.ok(firstPageId);
  assert.deepEqual(
    host.unifiedTabs.value.map(tab => tab.key),
    ['plugin:lingxi-terminal:shell', `page:${firstPageId}`],
  );
  assert.equal(host.activeTabKey.value, `page:${firstPageId}`);

  const blankTab = host.unifiedTabs.value.find(tab => tab.key === `page:${firstPageId}`);
  assert.ok(blankTab);
  host.closeUnifiedTab(blankTab);
  await delay(0);
  await nextTick();

  assert.equal(h.getState().tabs.length, 0);
  assert.equal(preview.tabs.value.length, 0);
  assert.deepEqual(host.unifiedTabs.value.map(tab => tab.key), ['plugin:lingxi-terminal:shell']);
  assert.equal(host.activeTabKey.value, 'plugin:lingxi-terminal:shell');

  host.createNewTab();
  await delay(0);
  await nextTick();

  const secondPageId = preview.activeTabId.value;
  assert.ok(secondPageId);
  assert.notEqual(secondPageId, firstPageId);
  assert.equal(h.getState().tabs.length, 1);
  assert.deepEqual(
    host.unifiedTabs.value.map(tab => tab.key),
    ['plugin:lingxi-terminal:shell', `page:${secondPageId}`],
  );
  assert.equal(host.activeTabKey.value, `page:${secondPageId}`);

  const terminalTab = host.unifiedTabs.value.find(tab => tab.key === 'plugin:lingxi-terminal:shell');
  assert.ok(terminalTab);
  host.closeUnifiedTab(terminalTab);
  await nextTick();

  const lastBlankTab = host.unifiedTabs.value.find(tab => tab.key === `page:${secondPageId}`);
  assert.ok(lastBlankTab);
  host.closeUnifiedTab(lastBlankTab);
  await delay(0);
  await nextTick();

  assert.equal(host.previewPanelOpen.value, false);
  assert.equal(preview.open.value, false);
  assert.deepEqual(preview.tabs.value, []);
  assert.equal(preview.activeTabId.value, '');
  assert.equal(host.activeTabKey.value, '');
});
