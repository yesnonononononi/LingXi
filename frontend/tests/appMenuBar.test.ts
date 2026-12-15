/**
 * 左上角标题栏菜单条回归守卫（分组结构 + 动作 1:1 接线 + 文案随状态翻转）。
 *
 * <p><b>钉住的用户可见契约：</b>菜单条只有「应用」「视图」两组，应用组依次是
 * 设置 / 关于与更新 / 重启 / 退出（重启前有分隔线），视图组的两项文案按当前状态写
 * 「点了会变成什么」；每一项点下去只触发它自己的那一个回调。</p>
 *
 * <p>为什么值得测：构建器把 6 个宿主回调映射成菜单项，接错一行（例如「退出」挂上
 * 「重启」的回调）类型系统看不出来，用户点退出却重启了。DOM 渲染与浮层定位归
 * Electron 冒烟，本文件跑在 node 里。</p>
 */

import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {test} from 'node:test';
import {fileURLToPath} from 'node:url';
import type {MenuBarBackendEntry, MenuBarHost} from '../src/components/common/appMenuBar';
import {buildMenuBarGroups} from '../src/components/common/appMenuBar';
import {setPreference} from '../src/i18n';
import {messages} from '../src/i18n/messages';

// 断言按中文口径写：node 里没有 navigator，语言会落到 en-US，先把偏好钉死
setPreference('zh-CN');

/** 读源文件并先做金丝雀校验，避免「路径写错 → 找不到 → 静默变绿」。 */
function readSource(relativeUrl: string, canary: string): string {
  const source = readFileSync(fileURLToPath(new URL(relativeUrl, import.meta.url)), 'utf8');
  assert.ok(source.includes(canary), `读到的不是目标文件（金丝雀未命中）：${relativeUrl}`);
  return source;
}

const DEFAULT_BACKENDS: readonly MenuBarBackendEntry[] = [
  {instanceId: 'local-1', alias: '本机桌面端', baseUrl: 'http://localhost:8088'},
  {instanceId: 'remote-1', alias: 'remote', baseUrl: 'https://alt.wriai.cn'},
];

/** 造一份「每个动作各记一笔」的宿主替身。 */
function createHost(overrides: Partial<MenuBarHost> = {}): { host: MenuBarHost; calls: string[]; switched: MenuBarBackendEntry[] } {
  const calls: string[] = [];
  const switched: MenuBarBackendEntry[] = [];
  const record = (name: string) => () => {
    calls.push(name);
  };
  const host: MenuBarHost = {
    sidebarCollapsed: false,
    isDark: false,
    backends: DEFAULT_BACKENDS,
    currentBackendUrl: 'http://localhost:8088',
    openSettings: record('openSettings'),
    openAbout: record('openAbout'),
    switchBackend: (entry) => {
      calls.push('switchBackend');
      switched.push(entry);
    },
    openRemoteAccess: record('openRemoteAccess'),
    refreshBackends: record('refreshBackends'),
    toggleSidebar: record('toggleSidebar'),
    toggleTheme: record('toggleTheme'),
    reloadPage: record('reloadPage'),
    relaunch: record('relaunch'),
    quit: record('quit'),
    ...overrides,
  };
  return {host, calls, switched};
}

test('菜单条只有「应用」「视图」两组，页签名走 i18n', () => {
  const {host} = createHost();
  const groups = buildMenuBarGroups(host);

  assert.deepEqual(groups.map(group => group.key), ['app', 'view']);
  const dict = messages['zh-CN'] as Record<string, Record<string, Record<string, string>>>;
  assert.equal(groups[0].label, dict.chat.menuBar.app);
  assert.equal(groups[1].label, dict.chat.menuBar.view);
});

test('应用组：设置 / 关于与更新 / 切换后端 / 重启 / 退出，仅重启前有分隔线', () => {
  const {host} = createHost();
  const [appGroup] = buildMenuBarGroups(host);

  assert.deepEqual(appGroup.items.map(item => item.key), ['settings', 'about', 'switchBackend', 'relaunch', 'quit']);
  assert.deepEqual(appGroup.items.map(item => item.separatorBefore === true), [false, false, false, true, false]);
  assert.ok(appGroup.items.every(item => item.disabled !== true), '五项都必须可用，禁止摆一个灰的摆设');
});

test('每一项只触发自己的回调，不串台', () => {
  const {host, calls} = createHost();
  const items = buildMenuBarGroups(host).flatMap(group => group.items);
  // itemKey → 应该被调到的宿主回调（两者不同名：菜单项说的是「做什么」，回调说的是「谁去做」）
  const expected: Record<string, string | null> = {
    settings: 'openSettings',
    about: 'openAbout',
    switchBackend: null,
    relaunch: 'relaunch',
    quit: 'quit',
    toggleSidebar: 'toggleSidebar',
    toggleTheme: 'toggleTheme',
    reloadPage: 'reloadPage',
  };

  assert.deepEqual(items.map(item => item.key).sort(), Object.keys(expected).sort(), '菜单项集合变了，同步更新本用例的期望表');
  for (const item of items) {
    calls.length = 0;
    if (expected[item.key] === null) {
      assert.equal(item.onSelect, undefined, `${item.key} 是子菜单触发器，不应该直接触发命令`);
      assert.ok((item.children?.length ?? 0) > 0, `${item.key} 必须带子菜单条目`);
      continue;
    }
    item.onSelect?.();
    assert.deepEqual(calls, [expected[item.key]], `菜单项 ${item.key} 触发错了动作`);
  }
});

test('切换后端子菜单：标注当前后端、点其它后端触发切换、底部提供管理后端入口', () => {
  const {host, calls, switched} = createHost();
  const [appGroup] = buildMenuBarGroups(host);
  const submenu = appGroup.items.find(item => item.key === 'switchBackend')?.children ?? [];

  assert.deepEqual(submenu.map(item => item.key), ['backend-local-1', 'backend-remote-1', 'manageBackends']);
  assert.equal(submenu[0].checked, true);
  assert.equal(submenu[1].checked, false);
  assert.equal(submenu[2].separatorBefore, true);

  submenu[0].onSelect?.();
  assert.deepEqual(calls, [], '点当前正在使用的后端不应触发切换');

  submenu[1].onSelect?.();
  assert.deepEqual(calls, ['switchBackend']);
  assert.deepEqual(switched, [DEFAULT_BACKENDS[1]]);

  calls.length = 0;
  submenu[2].onSelect?.();
  assert.deepEqual(calls, ['openRemoteAccess']);

  const emptySubmenu = buildMenuBarGroups(createHost({backends: []}).host)[0]
    .items.find(item => item.key === 'switchBackend')?.children ?? [];
  assert.deepEqual(emptySubmenu.map(item => item.key), ['backend-empty', 'manageBackends']);
  assert.equal(emptySubmenu[0].disabled, true);
  assert.equal(emptySubmenu[1].disabled, undefined);
});

test('视图组文案写「点了会变成什么」：按收起态与明暗翻转', () => {
  const collapsed = buildMenuBarGroups(createHost({sidebarCollapsed: true, isDark: false}).host)[1];
  const expanded = buildMenuBarGroups(createHost({sidebarCollapsed: false, isDark: true}).host)[1];
  const dict = messages['zh-CN'] as Record<string, Record<string, Record<string, string>>>;

  assert.equal(collapsed.items[0].label, dict.chat.menuBar.expandSidebar);
  assert.equal(collapsed.items[1].label, dict.chat.menuBar.toDark);
  assert.equal(collapsed.items[2].key, 'reloadPage');
  assert.equal(collapsed.items[2].label, dict.chat.menuBar.reloadPage);
  assert.equal(collapsed.items[2].separatorBefore, true);
  assert.equal(expanded.items[0].label, dict.chat.menuBar.collapseSidebar);
  assert.equal(expanded.items[1].label, dict.chat.menuBar.toLight);
  assert.equal(expanded.items[2].key, 'reloadPage');
  assert.equal(expanded.items[2].label, dict.chat.menuBar.reloadPage);
  assert.equal(expanded.items[2].separatorBefore, true);
});

test('菜单条挂在横跨全屏的顶栏，侧栏开合不再把它挤没，且重载与切后端走同一套底层链路', () => {
  const topBar = readSource('../src/components/chat/ChatTopBar.vue', 'data-slot="chat-top-bar"');
  const remoteTab = readSource('../src/views/settings/tabs/RemoteAccessTab.vue', 'settings.remote.backendSwitch');

  assert.match(topBar, /<AppMenuBar\s+:groups="menuBarGroups"\s*\/>/);
  assert.match(topBar, /reloadPage:\s*\(\)\s*=>\s*void reloadPage\(\)/);
  assert.match(topBar, /switchRemoteBackend/);
  assert.match(remoteTab, /switchRemoteBackend/);
  assert.doesNotMatch(topBar, /window\.location\.reload/);
});

test('主进程在 app.whenReady 中移除默认重载快捷键，并提供 app:reload IPC 通道', () => {
  const mainCjs = readSource('../electron/main.cjs', 'function configureApplicationMenu()');
  assert.match(mainCjs, /Menu\.setApplicationMenu\(null\)/);
  assert.doesNotMatch(mainCjs, /role:\s*['"](?:reload|forceReload|viewMenu)['"]/);
  assert.match(mainCjs, /app\.whenReady\(\)\.then\(async\s*\(\)\s*=>\s*\{[\s\S]*?configureApplicationMenu\(\);/);
  assert.match(mainCjs, /ipcMain\.handle\('app:reload'[\s\S]*?mainWindow\.webContents\.reload\(\)/);

  const preloadCjs = readSource('../electron/preload.cjs', 'contextBridge.exposeInMainWorld');
  assert.match(preloadCjs, /reloadPage:\s*\(\)\s*=>\s*ipcRenderer\.invoke\('app:reload'\)/);
});
