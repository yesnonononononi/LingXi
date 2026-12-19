'use strict';
/**
 * 插件悬浮窗口的宿主契约守卫（静态，无桌面会话即可跑）。
 *
 * <p><b>为什么是静态守卫而不是运行期断言：</b>这条链路旧版靠一个 Electron 主进程自建窗口、
 * 回读 `isAlwaysOnTop / isFocusable / isVisible` 来断言。宿主换成 Tauri 后这些属性由 Rust 建窗链
 * 决定，前端与探针都<b>回读不到</b> —— 唯一的机器可检事实就是「建窗代码本身写了哪些属性」。
 * 透明合成与真实穿透只能人工核对，见 `scripts/plugin-window-smoke.md`。</p>
 *
 * <p>锁三件事：</p>
 * <ol>
 *   <li>建窗链上五个 OS 属性的**默认值**（透明 / 无边框 / 不占任务栏 / 置顶 / 不抢焦点）与
 *       「创建即点击穿透」（click_through 为 manual/always 时建完立刻 ignore cursor events）；</li>
 *   <li>容器页 URL 的 query 契约：Rust 拼的 query、Vite 构建入口、引导脚本读的是同一组参数；</li>
 *   <li>窗口页桥（`window.pluginWindowAPI`）用到的命令名与 SHELL_CMD / Rust 注册表一致 ——
 *       通道改名而桥没跟上，表现就是插件窗口按钮全无反应，且没有任何运行期报错。</li>
 * </ol>
 */
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const FRONTEND_ROOT = path.resolve(__dirname, '..');
const WINDOWS_RS = path.join(FRONTEND_ROOT, 'src-tauri', 'src', 'plugin_windows.rs');
const LIB_RS = path.join(FRONTEND_ROOT, 'src-tauri', 'src', 'lib.rs');
const BRIDGE_TS = path.join(FRONTEND_ROOT, 'src', 'utils', 'tauriBridge.ts');
const BOOTSTRAP_TS = path.join(FRONTEND_ROOT, 'src', 'plugin-window', 'bootstrap.ts');
const VITE_CONFIG = path.join(FRONTEND_ROOT, 'vite.config.ts');

const read = file => fs.readFileSync(file, 'utf8');

/**
 * 取出建窗链上的默认值表：`let <name> = opts.and_then(|o| o.<field>).unwrap_or(<value>);`。
 *
 * @param {string} source plugin_windows.rs 源码
 * @returns {Record<string, boolean>} 变量名 → 默认值（只收布尔字面量）
 */
function readWindowDefaults(source) {
  const defaults = {};
  const pattern = /let\s+([a-z_]+)\s*=\s*opts\s*\.and_then\(\|[a-z]+\|\s*[a-z]+\.[a-z_]+\)\s*\.unwrap_or\((true|false)\);/g;
  let match;
  while ((match = pattern.exec(source)) !== null) defaults[match[1]] = match[2] === 'true';
  return defaults;
}

/** SHELL_CMD 常量表 → 命令名数组。 */
function readShellCmds(source) {
  const block = /export const SHELL_CMD = \{([\s\S]*?)\} as const;/.exec(source);
  assert.ok(block, 'tauriBridge.ts 中未找到 SHELL_CMD 常量表');
  const cmds = {};
  for (const line of block[1].split(/\r?\n/)) {
    const match = /^\s*([A-Za-z0-9_]+):\s*'([a-z0-9_]+)',?\s*$/.exec(line);
    if (match) cmds[match[1]] = match[2];
  }
  return cmds;
}

/** lib.rs 的 generate_handler![...] 注册表 → 命令名数组。 */
function readRustHandlers(source) {
  const block = /tauri::generate_handler!\[([\s\S]*?)\]/.exec(source);
  assert.ok(block, 'lib.rs 中未找到 tauri::generate_handler![...]');
  const cmds = [];
  for (const raw of block[1].split(/\r?\n/)) {
    const line = raw.replace(/\/\/.*$/, '').trim();
    const match = /^([a-z0-9_]+),?$/.exec(line);
    if (match) cmds.push(match[1]);
  }
  return cmds;
}

test('建窗链：五个 OS 属性的默认值不许漂移（透明 / 无边框 / 不占任务栏 / 置顶 / 不抢焦点）', () => {
  const source = read(WINDOWS_RS);
  const defaults = readWindowDefaults(source);
  assert.deepEqual(
    {
      transparent: defaults.transparent,
      frame: defaults.frame,
      has_shadow: defaults.shadow,
      resizable: defaults.resizable,
      skip_taskbar: defaults.skip_taskbar,
      always_on_top: defaults.always_on_top,
      focusable: defaults.focusable,
    },
    {
      transparent: true,
      frame: false,
      has_shadow: false,
      resizable: false,
      skip_taskbar: true,
      always_on_top: true,
      focusable: false,
    },
    '插件悬浮窗口的默认形态变了：无边框透明、不可缩放、不占任务栏、置顶、不抢焦点是它的产品定义',
  );
});

test('建窗链：默认值真的被接到 WebviewWindowBuilder 上，不是算了不用', () => {
  const source = read(WINDOWS_RS);
  const chain = /WebviewWindowBuilder::new\([\s\S]*?\.visible\([^)]*\);/.exec(source);
  assert.ok(chain, '未找到 WebviewWindowBuilder::new(...) ... .visible(...) 的建窗链');
  for (const [method, arg] of [
    ['transparent', 'transparent'],
    ['decorations', 'frame'],
    ['shadow', 'shadow'],
    ['resizable', 'resizable'],
    ['skip_taskbar', 'skip_taskbar'],
    ['always_on_top', 'always_on_top'],
    ['focused', 'focusable'],
  ]) {
    assert.match(chain[0], new RegExp(`\\.${method}\\(${arg}\\)`),
      `建窗链必须调用 .${method}(${arg})：默认值算出来却没接到 builder 上等于没设`);
  }
  assert.match(chain[0], /\.visible\(false\)/, '窗口必须先隐藏创建，由 show 流程显式显示（否则启动时会闪一下）');
});

test('建窗链：click_through 为 manual/always 时建完立刻置穿透', () => {
  const source = read(WINDOWS_RS);
  assert.match(source, /\.unwrap_or\("never"\)/, 'click_through 默认模式应为 never（显式声明才穿透）');
  const flow = /let initial_ignore = matches!\([\s\S]*?set_ignore_cursor_events\(true\)/.exec(source);
  assert.ok(flow, '未找到「建窗后按 click_through 模式调用 set_ignore_cursor_events(true)」的流程');
  assert.match(flow[0], /"manual"\s*\|\s*"always"/, 'manual 与 always 两种模式都必须在创建时就置穿透');
});

test('容器页：query 契约在 Rust、Vite 入口与引导脚本三处一致', () => {
  const rust = read(WINDOWS_RS);
  assert.match(rust, /"plugin-window\.html\?plugin=\{\}&window=\{\}&entry=\{\}"|plugin-window\.html\?plugin=/,
    'Rust 侧必须用 plugin-window.html?plugin=&window=&entry= 这个 query 形态');

  const vite = read(VITE_CONFIG);
  assert.match(vite, /pluginWindow:\s*resolve\(__dirname,\s*'plugin-window\.html'\)/,
    'vite.config.ts 必须把 plugin-window.html 登记为构建入口（否则 dist 里没有容器页）');

  const bootstrap = read(BOOTSTRAP_TS);
  for (const name of ['plugin', 'window', 'entry']) {
    assert.match(bootstrap, new RegExp(`params\\.get\\('${name}'\\)`),
      `引导脚本必须读 query 参数 ${name}：Rust 拼了而这里不读就是断链`);
  }
  assert.match(bootstrap, /const entry = .*'dist\/window\.js'/, 'entry 缺省必须是 dist/window.js（插件的窗口入口约定）');
});

test('窗口页桥：window.pluginWindowAPI 用到的命令都在 SHELL_CMD 里且 Rust 已注册', () => {
  const bridge = read(BRIDGE_TS);
  const cmds = readShellCmds(bridge);
  const registered = new Set(readRustHandlers(read(LIB_RS)));

  const bridgeBody = /window\.pluginWindowAPI = \{([\s\S]*?)\n  \};/.exec(bridge);
  assert.ok(bridgeBody, 'tauriBridge.ts 中未找到 window.pluginWindowAPI 的装配块');
  const referenced = [...bridgeBody[1].matchAll(/SHELL_CMD\.([A-Za-z0-9_]+)/g)].map(match => match[1]);
  assert.ok(referenced.length >= 12, `窗口页桥引用的命令数异常偏少（${referenced.length}）`);

  const missingInShell = referenced.filter(key => !(key in cmds));
  assert.deepEqual(missingInShell, [], `窗口页桥引用了 SHELL_CMD 里不存在的键：${missingInShell.join(', ')}`);

  const names = new Set(referenced.map(key => cmds[key]));
  assert.equal(names.size, new Set(referenced).size, '同一个命令名被两个 SHELL_CMD 键指向（桥里会出现重名调用）');
  for (const name of names) {
    assert.match(name, /^plugin_window_/, `窗口页桥只应调用 plugin_window_* 自窗口命令，收到 ${name}`);
    assert.equal(registered.has(name), true, `Rust 侧未注册 ${name}（generate_handler! 里缺失）`);
  }
});

test('窗口页桥：三个宿主事件名与 Rust emit 侧一致', () => {
  const bridge = read(BRIDGE_TS);
  const rust = read(WINDOWS_RS);
  for (const event of ['plugin-window:command', 'plugin-window:cursor', 'plugin-window:visibility']) {
    assert.ok(bridge.includes(event), `窗口页桥未订阅 ${event}`);
    assert.ok(rust.includes(`"${event}"`), `Rust 侧未 emit ${event}（事件名漂移，前端永远收不到）`);
  }
});
