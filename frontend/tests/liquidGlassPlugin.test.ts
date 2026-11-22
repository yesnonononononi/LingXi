import assert from 'node:assert/strict';
import {mkdtempSync, readFileSync, rmSync} from 'node:fs';
import {createRequire} from 'node:module';
import {tmpdir} from 'node:os';
import {join, resolve} from 'node:path';
import {afterEach, beforeEach, test} from 'node:test';
import type {VNode} from 'vue';
import {initInstalledPlugins, resetInstalledPluginsForTest} from '../src/plugins/installedPlugins';
import {resetPluginHost, togglePlugin, usePluginHost} from '../src/plugins/pluginHost';
import type {ElectronPluginsAPI} from '../src/utils/platform';

const require = createRequire(import.meta.url);
const {
  installFromDir,
  listInstalledPlugins,
  readEntrySource,
  readAssetDataUrl,
} = require('../electron/plugins-manager.cjs') as {
  installFromDir: (root: string, sourceDir: string) => unknown;
  listInstalledPlugins: (root: string) => Array<{
    id: string;
    name: string;
    version: string;
    main: string;
    hostApiVersion: string;
    description: string;
    author: string;
  }>;
  readEntrySource: (root: string, id: string) => {
    manifest: {
      id: string;
      name: string;
      version: string;
      main: string;
      hostApiVersion: string;
      description: string;
      author: string;
    };
    source: string;
  };
  readAssetDataUrl: (root: string, id: string, rel: string) => string;
};

interface FakeStyleEl {
  attrs: Record<string, string>;
  textContent: string;
  setAttribute: (k: string, v: string) => void;
  getAttribute: (k: string) => string | null;
  remove: () => void;
}

function setupEnv(pluginsRoot: string) {
  const globals = globalThis as Record<string, unknown>;
  const prevWindow = globals.window;
  const prevStorage = globals.localStorage;
  const prevDocument = globals.document;
  const storageMap = new Map<string, string>();
  const styleNodes: FakeStyleEl[] = [];

  const api: ElectronPluginsAPI = {
    async list() {
      return { ok: true, plugins: listInstalledPlugins(pluginsRoot) };
    },
    async readEntry(pluginId) {
      const entry = readEntrySource(pluginsRoot, pluginId);
      return { ok: true, manifest: entry.manifest, source: entry.source };
    },
    async readAsset(req) {
      return { ok: true, dataUrl: readAssetDataUrl(pluginsRoot, req.id, req.path) };
    },
    async installFromDir() {
      return { ok: false, canceled: true };
    },
    async refresh() {
      return { ok: false, error: '测试环境不刷新快照' };
    },
    async uninstall() {
      return { ok: true };
    },
    async openDir() {
      return { ok: true };
    },
  };

  globals.window = { electronAPI: { plugins: api } };
  globals.localStorage = {
    getItem: (k: string) => storageMap.get(k) ?? null,
    setItem: (k: string, v: string) => { storageMap.set(k, String(v)); },
    removeItem: (k: string) => { storageMap.delete(k); },
  };
  globals.document = {
    head: {
      querySelectorAll: () => [...styleNodes],
      appendChild: (node: FakeStyleEl) => { styleNodes.push(node); },
    },
    createElement: () => {
      const attrs: Record<string, string> = {};
      const node: FakeStyleEl = {
        attrs,
        textContent: '',
        setAttribute: (k, v) => { attrs[k] = v; },
        getAttribute: k => attrs[k] ?? null,
        remove: () => {
          const idx = styleNodes.indexOf(node);
          if (idx >= 0) styleNodes.splice(idx, 1);
        },
      };
      return node;
    },
  };

  return {
    storageMap,
    styleNodes,
    restore() {
      if (prevWindow === undefined) delete globals.window;
      else globals.window = prevWindow;
      if (prevStorage === undefined) delete globals.localStorage;
      else globals.localStorage = prevStorage;
      if (prevDocument === undefined) delete globals.document;
      else globals.document = prevDocument;
    },
  };
}

function collectVNodes(node: unknown, out: VNode[] = []): VNode[] {
  if (!node || typeof node !== 'object') return out;
  if (Array.isArray(node)) {
    for (const child of node) collectVNodes(child, out);
    return out;
  }
  const vnode = node as VNode;
  out.push(vnode);
  if (Array.isArray(vnode.children)) collectVNodes(vnode.children, out);
  return out;
}

let tempRoot: string | null = null;
let restoreEnv: (() => void) | null = null;

beforeEach(() => {
  resetPluginHost();
  resetInstalledPluginsForTest();
});

afterEach(() => {
  resetPluginHost();
  resetInstalledPluginsForTest();
  restoreEnv?.();
  restoreEnv = null;
  if (tempRoot) {
    rmSync(tempRoot, { recursive: true, force: true });
    tempRoot = null;
  }
});

test('液态玻璃主题包插件可安装、应用注入整套样式/槽位/设置页 Tab、实时调参并完整卸载回收', async () => {
  tempRoot = mkdtempSync(join(tmpdir(), 'lx-liquid-glass-'));
  const pluginSourceDir = resolve(process.cwd(), '../plugins/liquid-glass-theme');
  installFromDir(tempRoot, pluginSourceDir);

  const env = setupEnv(tempRoot);
  restoreEnv = env.restore;

  await initInstalledPlugins();
  const host = usePluginHost();

  // 安装后未应用前不执行插件代码
  assert.equal(host.plugins.value.length, 1);
  assert.equal(host.plugins.value[0]?.id, 'liquid-glass-theme');
  assert.equal(host.plugins.value[0]?.active, false);
  assert.equal(env.styleNodes.length, 0);
  assert.equal(host.settingsTabs.length, 0);

  // 点击应用后加载插件
  await togglePlugin('liquid-glass-theme');
  assert.equal(host.plugins.value[0]?.active, true);
  assert.equal(env.styleNodes.length, 1);

  const initialCss = env.styleNodes[0]?.textContent ?? '';
  assert.match(initialCss, /--lx-canvas:\s*#070b14/);
  assert.match(initialCss, /html\.light,\s*html\[data-theme="light"\]/);
  assert.match(initialCss, /--lx-input-surface:\s*transparent/);
  // 断言必须锁到「哪条规则带了哪个声明」，不能只搜选择器出现：侧栏按钮的 hover 规则里也含同一选择器，只搜出现等于没验。
  assert.match(initialCss, /--lx-lg-input-surface:\s*rgba\(/);
  assert.match(initialCss, /--lx-lg-control-surface:\s*rgba\(/);
  // 浮层压底：半透明 --lx-surface 再叠 /95 只剩 ≈0.59 alpha（实测 oklab alpha 0.588627），
  // 浮层底下的正文会透上来。因此浮层必须走独立的、与不透明度滑块无关的高不透明令牌。
  assert.match(initialCss, /--lx-lg-overlay-surface:\s*rgba\(11, 17, 31, 0\.94\)/);
  assert.match(initialCss, /html\.light,\s*html\[data-theme="light"\]\s*\{[^}]*--lx-lg-overlay-surface:\s*rgba\(250, 252, 255, 0\.96\)/);
  const overlayRule = initialCss.match(/\[data-slot="chat-input-command-menu"\][^{]*\{[^}]*\}/)?.[0] ?? '';
  assert.ok(overlayRule, '缺少浮层压底规则块');
  for (const slot of [
    'chat-input-agent-menu',
    'chat-input-effort-menu',
    'chat-input-access-menu',
    'chat-input-plus-menu',
    'chat-input-plus-submenu',
    'chat-input-usage-tip',
    'project-selector-menu',
    'context-menu',
    'tree-menu',
    'select-menu',
  ]) {
    assert.ok(overlayRule.includes(`[data-slot="${slot}"]`), `浮层压底漏了 ${slot}`);
  }
  for (const testId of ['pending-interaction-dock', 'pending-chat-queue', 'command-approval-group', 'plan-card', 'approval-card', 'choice-card']) {
    assert.ok(overlayRule.includes(`[data-testid="${testId}"]`), `浮层压底漏了 ${testId}`);
  }
  assert.match(overlayRule, /background:\s*var\(--lx-lg-overlay-surface\)\s*!important/);
  assert.match(initialCss, /\[data-slot="chat-input-shell"\]\s*\{[^}]*background:\s*var\(--lx-lg-input-surface\)\s*!important/);
  assert.match(initialCss, /\[data-slot="chat-input-shell"\]\s*\{[^}]*backdrop-filter:\s*blur\(20px\)\s*saturate\(175%\)\s*!important/);
  assert.match(initialCss, /\[data-slot="chat-input-card"\]\s*\{[^}]*background:\s*transparent\s*!important/);
  // 聚焦光环（ring）已废弃：换成右上角气泡装饰，光环一旦回流就是回退缺陷。
  assert.doesNotMatch(initialCss, /0 0 0 3px/);
  assert.match(initialCss, /\[data-slot="chat-input-shell"\]:focus-within\s*\{[^}]*border-color:\s*color-mix\(in srgb, var\(--lx-accent\) 52%/);
  assert.match(initialCss, /\[data-slot="chat-input-shell"\]::after\s*\{[^}]*background-image:\s*url\("data:image\/svg\+xml;base64,[^"]+"\),\s*conic-gradient\(/);
  assert.match(initialCss, /\[data-slot="chat-input-shell"\]::before\s*\{[^}]*mask-composite:\s*exclude/);
  assert.match(initialCss, /aside\[data-slot="sidebar"\]\s*\{[^}]*background-color:\s*var\(--lx-surface-sidebar\)\s*!important/);
  assert.match(initialCss, /\[data-slot="sidebar-new-session"\],\s*\[data-slot="sidebar-filter-input"\]\s*\{[^}]*background:\s*var\(--lx-lg-control-surface\)\s*!important/);
  assert.match(initialCss, /\[data-slot="workspace-row"\]\[data-active\],\s*\[data-slot="session-row"\]\[data-active\]\s*\{[^}]*background:\s*color-mix\(in srgb, var\(--lx-accent\) 16%/);
  assert.match(initialCss, /\[data-slot="project-selector-trigger"\]\s*\{[^}]*background:\s*var\(--lx-lg-control-surface\)\s*!important/);
  assert.match(initialCss, /\[data-slot="process-tool-detail"\]/);
  assert.match(initialCss, /\[data-slot="process-panel"\]\s*\[data-slot="process-thought"\],\s*\[data-slot="process-panel"\]\s*\[data-slot="process-tool"\]\s*\{[^}]*background:\s*transparent\s*!important/);

  // 槽位组件真实挂载且可渲染 VNode
  const bgSlot = host.pluginSlots.background.surface as unknown as { render?: () => VNode };
  assert.ok(bgSlot?.render);
  const bgVnode = bgSlot.render();
  assert.equal(bgVnode.props?.class, 'lx-lg-aurora');

  const usageSlot = host.pluginSlots.chatInput.contextUsage as unknown as {
    setup?: (props: Record<string, unknown>) => () => VNode;
  };
  assert.ok(usageSlot?.setup);
  const renderUsage = usageSlot.setup({
    isDark: true,
    hasUsage: true,
    contextUsageText: '42.5% · 85K / 200K',
    contextUsageTip: '已使用 42.5%',
    contextRingDash: '16 38',
    tooltipVisible: true,
  });
  const usageNodes = collectVNodes(renderUsage());
  assert.ok(usageNodes.some(n => n.children === '42.5%'));
  assert.ok(usageNodes.some(n => n.props?.role === 'tooltip'));

  // 设置页 Tab 注册，并可通过面板控件实时修改色调、模糊度与槽位开关
  assert.equal(host.settingsTabs.length, 1);
  assert.equal(host.settingsTabs[0]?.key, 'plugin:liquid-glass-theme:appearance');
  assert.equal(host.settingsTabs[0]?.title, '液态玻璃');

  const panelComp = host.settingsTabs[0]?.component as unknown as { render?: () => VNode };
  assert.ok(panelComp?.render);

  const vnodes = collectVNodes(panelComp.render());
  const auroraSwatch = vnodes.find(n => n.props?.['data-lg-palette'] === 'aurora');
  const blurSlider = vnodes.find(n => n.props?.type === 'range' && n.props?.max === 36);
  const auroraToggle = vnodes.find(n => n.props?.['data-lg-toggle'] === 'auroraBg');
  assert.ok(auroraSwatch && blurSlider && auroraToggle);

  (auroraSwatch.props?.onClick as () => void)();
  (blurSlider.props?.onInput as (e: { target: { value: string } }) => void)({ target: { value: '32' } });
  (auroraToggle.props?.onClick as () => void)();

  assert.equal(env.styleNodes.length, 1);
  const updatedCss = env.styleNodes[0]?.textContent ?? '';
  assert.match(updatedCss, /--lx-canvas:\s*#0a0816/);
  assert.match(updatedCss, /backdrop-filter:\s*blur\(32px\)/);
  assert.equal(host.pluginSlots.background.surface, undefined);

  // 气泡装饰可单独关掉：关掉后整条 3D 装饰规则必须消失，而不是留个不可见壳子
  // 每次点击都要重新渲染面板再取按钮：onClick 里的 `!enabled` 是渲染时快照，复用旧 vnode 会连续写同一个值。
  const clickOrnamentToggle = () => {
    const toggle = collectVNodes(panelComp.render()).find(n => n.props?.['data-lg-toggle'] === 'inputOrnament');
    assert.ok(toggle);
    (toggle.props?.onClick as () => void)();
  };
  clickOrnamentToggle();
  assert.doesNotMatch(env.styleNodes[0]?.textContent ?? '', /\[data-slot="chat-input-shell"\]::after/);
  clickOrnamentToggle();
  assert.match(env.styleNodes[0]?.textContent ?? '', /\[data-slot="chat-input-shell"\]::after/);

  const savedRaw = env.storageMap.get('lx_plugin_data:liquid-glass-theme:config');
  assert.ok(savedRaw);
  const saved = JSON.parse(savedRaw) as { palette: string; blurPx: number; auroraBg: boolean };
  assert.equal(saved.palette, 'aurora');
  assert.equal(saved.blurPx, 32);
  assert.equal(saved.auroraBg, false);

  // 停用后全部样式、槽位与设置页 Tab 彻底回收
  await togglePlugin('liquid-glass-theme');
  assert.equal(host.plugins.value[0]?.active, false);
  assert.equal(env.styleNodes.length, 0);
  assert.equal(host.pluginSlots.background.surface, undefined);
  assert.equal(host.pluginSlots.chatInput.contextUsage, undefined);
  assert.equal(host.settingsTabs.length, 0);
});

test('宿主保留输入外壳、侧边栏新会话按钮与项目选择器的插件语义锚点', () => {
  const inputArea = readFileSync(resolve(process.cwd(), 'src/components/chat/ChatInputArea.vue'), 'utf8');
  assert.match(inputArea, /data-slot="chat-input-shell"/);
  // 外壳底色必须是可被主题包覆盖的令牌（原断言盯的是从未定义过的 --lx-input-surface 幽灵令牌）
  assert.match(inputArea, /:background-color="'var\(--lx-canvas\)'"/);

  // 浮层锚点：主题包只能按 data-slot / data-testid 覆盖材质，缺锚点就等于那层玻璃救不回来
  for (const slot of ['chat-input-command-menu', 'chat-input-agent-menu', 'chat-input-effort-menu']) {
    assert.match(inputArea, new RegExp(`data-slot="${slot}"`), `ChatInputArea 缺浮层锚点：${slot}`);
  }
  const accessMenu = readFileSync(resolve(process.cwd(), 'src/components/chat/ChatInputAccessMenu.vue'), 'utf8');
  assert.match(accessMenu, /data-slot="chat-input-access-menu"/);

  const plusMenu = readFileSync(resolve(process.cwd(), 'src/components/chat/ChatInputPlusMenu.vue'), 'utf8');
  assert.match(plusMenu, /data-slot="chat-input-plus-menu"/);
  // 二级面板 5 个分组各挂一处，少一处就有分组漏玻璃
  assert.equal((plusMenu.match(/data-slot="chat-input-plus-submenu"/g) ?? []).length, 5);

  const usage = readFileSync(resolve(process.cwd(), 'src/components/chat/ChatInputContextUsage.vue'), 'utf8');
  assert.match(usage, /data-slot="chat-input-usage-tip"/);

  const projectDropdown = readFileSync(resolve(process.cwd(), 'src/components/chat/ProjectDropdown.vue'), 'utf8');
  assert.match(projectDropdown, /data-slot="project-selector-menu"/);

  const contextMenu = readFileSync(resolve(process.cwd(), 'src/components/common/ContextMenu.vue'), 'utf8');
  assert.match(contextMenu, /data-slot="context-menu"/);

  const select = readFileSync(resolve(process.cwd(), 'src/components/common/LxSelect.vue'), 'utf8');
  assert.match(select, /data-slot="select-menu"/);

  const sidebar = readFileSync(resolve(process.cwd(), 'src/components/chat/Sidebar.vue'), 'utf8');
  assert.equal((sidebar.match(/data-slot="sidebar-new-session"/g) ?? []).length, 2);
  assert.match(sidebar, /data-slot="sidebar-filter-input"/);

  const workspaceTree = readFileSync(resolve(process.cwd(), 'src/components/chat/SidebarWorkspaceTree.vue'), 'utf8');
  assert.equal((workspaceTree.match(/data-slot="workspace-row"/g) ?? []).length, 2);
  assert.equal((workspaceTree.match(/:data-active="isWorkspaceActive\(group\.workspace\)/g) ?? []).length, 2);
  // 行内菜单有展开态与折叠态两个分支，两边都要锚点
  assert.equal((workspaceTree.match(/data-slot="tree-menu"/g) ?? []).length, 2);

  const dropdown = readFileSync(resolve(process.cwd(), 'src/components/chat/ProjectDropdown.vue'), 'utf8');
  assert.match(dropdown, /data-slot="project-selector-trigger"/);
  assert.match(dropdown, /data-slot="project-selector-menu"/);
});
