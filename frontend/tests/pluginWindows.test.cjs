/**
 * 插件通用多窗口宿主（W1–W7）单元测试与契约测试。
 */
'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');

const bounds = require('../electron/plugin-window-bounds.cjs');
const { SharedCursorSampler } = require('../electron/plugin-cursor-sampler.cjs');
const { PluginTrayRegistry, HOST_TRAY_LABELS } = require('../electron/plugin-tray.cjs');
const { normalizeManifest } = require('../electron/plugins-manager.cjs');
const {
  MAX_WINDOWS_PER_PLUGIN,
  MAX_WINDOWS_GLOBAL,
  registerPluginWindows,
} = require('../electron/plugin-windows.cjs');

function createManualClock() {
  let nextId = 1;
  const timers = new Map();
  return {
    setInterval(fn, ms) {
      const id = nextId++;
      timers.set(id, { fn, ms });
      return id;
    },
    clearInterval(id) {
      timers.delete(id);
    },
    activeCount() {
      return timers.size;
    },
    tickAll() {
      for (const entry of [...timers.values()]) {
        entry.fn();
      }
    },
  };
}

test('plugin-window-bounds: 默认落点、多显示器钳制与状态读写', () => {
  const primary = { x: 0, y: 0, width: 1920, height: 1080 };
  const displays = [{ workArea: primary }];

  const br = bounds.defaultRect({ width: 360, height: 540 }, primary, 'bottom-right');
  assert.equal(br.x, 1920 - 360 - bounds.EDGE_MARGIN);
  assert.equal(br.y, 1080 - 540 - bounds.EDGE_MARGIN);

  const center = bounds.defaultRect({ width: 200, height: 100 }, primary, 'center');
  assert.equal(center.x, 860);
  assert.equal(center.y, 490);

  // 存档略微越界但仍大部分可见 → 钳制进工作区
  const clamped = bounds.resolveInitialBounds({
    saved: { x: 1700, y: 600 },
    size: { width: 360, height: 540 },
    placement: 'bottom-right',
    displays,
    primaryArea: primary,
  });
  assert.equal(clamped.x, 1920 - 360);
  assert.equal(clamped.y, 1080 - 540);

  // 存档完全在已拔除的副屏上 → 回落主屏默认落点
  const fallback = bounds.resolveInitialBounds({
    saved: { x: 3000, y: 100 },
    size: { width: 360, height: 540 },
    placement: 'bottom-right',
    displays,
    primaryArea: primary,
  });
  assert.deepEqual(fallback, br);

  // 读写状态文件
  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'lx-win-bounds-'));
  try {
    const file = bounds.resolveStateFilePath(tmpDir, 'demo', 'float');
    assert.equal(bounds.writeWindowState(file, { x: 100, y: 200 }), true);
    assert.deepEqual(bounds.readWindowState(file), { x: 100, y: 200 });
  } finally {
    fs.rmSync(tmpDir, { recursive: true, force: true });
  }
});

test('plugin-cursor-sampler: 多窗口共享一条采样器，全部隐藏即停表', () => {
  const clock = createManualClock();
  let cursor = { x: 100, y: 200 };
  const sampler = new SharedCursorSampler({
    getCursorPoint: () => cursor,
    clock,
  });

  const gotA = [];
  const gotB = [];
  const unsubA = sampler.subscribe('p:a', pt => gotA.push(pt), { visible: true, intervalMs: 16 });
  const unsubB = sampler.subscribe('p:b', pt => gotB.push(pt), { visible: true, intervalMs: 16 });

  assert.equal(clock.activeCount(), 1);
  assert.equal(sampler.isRunning(), true);

  clock.tickAll();
  assert.equal(sampler.sampleCount, 1);
  assert.deepEqual(gotA, [{ x: 100, y: 200 }]);
  assert.deepEqual(gotB, [{ x: 100, y: 200 }]);

  // 隐藏 A，只剩 B 可见：仍只跑 1 条定时器，但只扇出给 B
  sampler.setWindowVisible('p:a', false);
  cursor = { x: 300, y: 400 };
  clock.tickAll();
  assert.equal(sampler.sampleCount, 2);
  assert.equal(gotA.length, 1);
  assert.deepEqual(gotB[1], { x: 300, y: 400 });

  // 全部隐藏：立即停表，推进时钟不再采样
  sampler.setWindowVisible('p:b', false);
  assert.equal(sampler.isRunning(), false);
  assert.equal(clock.activeCount(), 0);
  clock.tickAll();
  assert.equal(sampler.sampleCount, 2);

  // 恢复 A 可见：重新起表
  sampler.setWindowVisible('p:a', true);
  assert.equal(sampler.isRunning(), true);
  clock.tickAll();
  assert.equal(sampler.sampleCount, 3);
  assert.equal(gotA.length, 2);

  unsubA();
  unsubB();
  assert.equal(sampler.isRunning(), false);
});

test('plugin-tray: 宿主固定项与插件托盘贡献合并、勾选态派生及摘除', () => {
  const registry = new PluginTrayRegistry();
  registry.setPluginItems('float-widget', [
    { id: 'toggle', label: '显示挂件', type: 'checkbox', target: 'window:float' },
    { id: 'roam', label: '自由漫游', type: 'normal', target: 'command:toggle-roam' },
  ]);

  let toggled = null;
  let sentCmd = null;
  const tpl = registry.buildTemplate({
    isWindowVisible: (pid, wid) => pid === 'float-widget' && wid === 'float',
    onToggleWindow: (pid, wid) => {
      toggled = `${pid}:${wid}`;
    },
    onSendCommand: (pid, cmd) => {
      sentCmd = `${pid}:${cmd}`;
    },
  });

  assert.equal(tpl[0].label, HOST_TRAY_LABELS.showMain);
  assert.equal(tpl[tpl.length - 1].label, HOST_TRAY_LABELS.quitApp);
  const toggleItem = tpl.find(item => item.id === 'plugin-tray:float-widget:toggle');
  assert.equal(toggleItem.type, 'checkbox');
  assert.equal(toggleItem.checked, true);
  toggleItem.click();
  assert.equal(toggled, 'float-widget:float');

  const cmdItem = tpl.find(item => item.id === 'plugin-tray:float-widget:roam');
  cmdItem.click();
  assert.equal(sentCmd, 'float-widget:toggle-roam');

  registry.removePluginItems('float-widget');
  const afterRemove = registry.buildTemplate({});
  assert.equal(afterRemove.some(item => String(item.id || '').startsWith('plugin-tray:')), false);
});

test('plugins-manager: 窗口权限、规格白名单、托盘引用校验与纯窗口插件', () => {
  // 缺少 window 权限时拒绝 contributes.windows
  assert.throws(
    () =>
      normalizeManifest({
        schemaVersion: 3,
        id: 'win-demo',
        name: 'Win Demo',
        version: '1.0.0',
        permissions: ['storage'],
        contributes: {
          windows: [{ id: 'float', entry: 'dist/window.js' }],
        },
      }),
    /window 权限/,
  );

  // tray 引用未声明的窗口 id 时拒绝
  assert.throws(
    () =>
      normalizeManifest({
        schemaVersion: 3,
        id: 'win-demo',
        name: 'Win Demo',
        version: '1.0.0',
        permissions: ['window'],
        contributes: {
          windows: [{ id: 'float', entry: 'dist/window.js' }],
          tray: [{ id: 't', label: '切窗', type: 'checkbox', target: 'window:missing' }],
        },
      }),
    /未声明的窗口 id/,
  );

  // 尺寸超限 1200 或禁止 fullscreen/webPreferences
  assert.throws(
    () =>
      normalizeManifest({
        schemaVersion: 3,
        id: 'win-demo',
        name: 'Win Demo',
        version: '1.0.0',
        permissions: ['window'],
        contributes: {
          windows: [{ id: 'float', entry: 'dist/window.js', window: { width: 1500 } }],
        },
      }),
    /1\.\.1200/,
  );

  assert.throws(
    () =>
      normalizeManifest({
        schemaVersion: 3,
        id: 'win-demo',
        name: 'Win Demo',
        version: '1.0.0',
        permissions: ['window'],
        contributes: {
          windows: [{ id: 'float', entry: 'dist/window.js', window: { fullscreen: true } }],
        },
      }),
    /不允许声明全屏/,
  );

  // 内置插件禁止 defaultVisible: true
  assert.throws(
    () =>
      normalizeManifest({
        schemaVersion: 3,
        id: 'win-demo',
        name: 'Win Demo',
        version: '1.0.0',
        builtin: true,
        permissions: ['window'],
        contributes: {
          windows: [{ id: 'float', entry: 'dist/window.js', defaultVisible: true }],
        },
      }),
    /defaultVisible/,
  );

  // 合法纯窗口插件（无 frontend.main）
  const valid = normalizeManifest({
    schemaVersion: 3,
    id: 'win-demo',
    name: 'Win Demo',
    version: '1.0.0',
    permissions: ['window'],
    contributes: {
      windows: [{ id: 'float', entry: 'dist/window.js', window: { width: 360, height: 540 } }],
      tray: [{ id: 't', label: '显示', type: 'checkbox', target: 'window:float' }],
    },
  });
  assert.equal(valid.id, 'win-demo');
  assert.equal(valid.main, null);
});

test('plugin-windows: 窗口池上限（单插件 4 / 全局 8）、越权 sender 拦截与停用全量回收', async () => {
  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'lx-win-pool-'));
  let nextWcId = 100;
  const createdWindows = [];
  const ipcHandlers = new Map();

  class FakeBrowserWindow {
    constructor(opts) {
      this.opts = opts;
      this._bounds = { x: opts.x, y: opts.y, width: opts.width, height: opts.height };
      this._visible = false;
      this._destroyed = false;
      this._events = new Map();
      this.webContents = {
        id: nextWcId++,
        isDestroyed: () => this._destroyed,
        setWindowOpenHandler: () => {},
        on: () => {},
        send: () => {},
      };
      createdWindows.push(this);
    }
    setAlwaysOnTop() {}
    setIgnoreMouseEvents() {}
    loadURL() {}
    getBounds() {
      return { ...this._bounds };
    }
    setBounds(b) {
      this._bounds = { ...b };
    }
    isVisible() {
      return this._visible;
    }
    showInactive() {
      this._visible = true;
    }
    hide() {
      this._visible = false;
    }
    isDestroyed() {
      return this._destroyed;
    }
    destroy() {
      this._destroyed = true;
      for (const fn of this._events.get('closed') || []) fn();
    }
    once(name, fn) {
      const list = this._events.get(name) || [];
      list.push(fn);
      this._events.set(name, list);
    }
  }

  const fakeScreen = {
    getPrimaryDisplay: () => ({ workArea: { x: 0, y: 0, width: 1920, height: 1080 } }),
    getAllDisplays: () => [{ workArea: { x: 0, y: 0, width: 1920, height: 1080 } }],
    getCursorScreenPoint: () => ({ x: 50, y: 50 }),
    on: () => {},
    removeListener: () => {},
  };

  const fakeIpcMain = {
    handle(channel, fn) {
      ipcHandlers.set(channel, fn);
    },
    removeHandler(channel) {
      ipcHandlers.delete(channel);
    },
    on() {},
    removeListener() {},
  };

  const host = registerPluginWindows({
    ipcMain: fakeIpcMain,
    BrowserWindow: FakeBrowserWindow,
    screen: fakeScreen,
    Menu: null,
    app: {},
    userDataDir: tmpDir,
    frontendRoot: tmpDir,
    isDev: true,
    assertTrustedSender: () => true,
  });

  try {
    const makeManifest = (id, count) => ({
      id,
      contributes: {
        windows: Array.from({ length: count }, (_, i) => ({
          id: `w${i}`,
          entry: 'dist/window.js',
        })),
        tray: [],
      },
    });

    host.registerPlugin(makeManifest('p1', 5));
    for (let i = 0; i < MAX_WINDOWS_PER_PLUGIN; i++) {
      host.openWindow('p1', `w${i}`);
    }
    assert.throws(() => host.openWindow('p1', 'w4'), /单插件|上限/);

    host.registerPlugin(makeManifest('p2', 4));
    for (let i = 0; i < 4; i++) {
      host.openWindow('p2', `w${i}`);
    }

    host.registerPlugin(makeManifest('p3', 1));
    assert.throws(() => host.openWindow('p3', 'w0'), new RegExp(`最多 ${MAX_WINDOWS_GLOBAL} 个`));

    // 未声明 id 拒绝
    assert.throws(() => host.openWindow('p3', 'undeclared'), /未在 manifest/);

    // 越权 sender 拦截
    const showHandler = ipcHandlers.get('plugin-window:show');
    await assert.rejects(() => showHandler({ sender: { id: 999999 } }), /未授权/);

    // 合法 sender 放行
    const okVis = await showHandler({ sender: { id: createdWindows[0].webContents.id } });
    assert.equal(okVis, true);

    // 停用全量回收
    host.unregisterPlugin('p1');
    assert.equal(createdWindows.slice(0, 4).every(w => w.isDestroyed()), true);
    // 释放配额后 p3 可以打开
    const h = host.openWindow('p3', 'w0');
    assert.equal(h.id, 'w0');
  } finally {
    host.close();
    fs.rmSync(tmpDir, { recursive: true, force: true });
  }
});
