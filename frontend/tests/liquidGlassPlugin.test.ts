import assert from 'node:assert/strict';
import {existsSync, mkdtempSync, readFileSync, rmSync} from 'node:fs';
import {createRequire} from 'node:module';
import {tmpdir} from 'node:os';
import {join, resolve} from 'node:path';
import {afterEach, beforeEach, test} from 'node:test';
import type {VNode} from 'vue';
import {initInstalledPlugins, resetInstalledPluginsForTest} from '../src/plugins/installedPlugins';
import {resetPluginHost, togglePlugin, usePluginHost} from '../src/plugins/pluginHost';
import {globalSlotRegistry, globalThemeService} from '../src/extensions';
import type {ElectronPluginsAPI} from '../src/utils/platform';

const require = createRequire(import.meta.url);
const {
  installFromDir,
  inspectPluginAt,
  listInstalledPlugins,
  readEntrySource,
  readAssetDataUrl,
} = require('../electron/plugins-manager.cjs') as {
  installFromDir: (root: string, sourceDir: string) => unknown;
  inspectPluginAt: (dir: string) => unknown;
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
    async inspect(pluginId) {
      return { ok: true, inspect: inspectPluginAt(join(pluginsRoot, pluginId)) };
    },
    async readEntry(pluginId) {
      const entry = readEntrySource(pluginsRoot, pluginId);
      return { ok: true, manifest: entry.manifest, source: entry.source, styles: entry.styles };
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

/**
 * 液态玻璃是第三方主题包，源码与构建产物不入库。
 *
 * <p>别人的克隆里没有这份目录，所以依赖插件本体的用例要跳过而不是变红；
 * 宿主侧的锚点断言（浮层材质、输入外壳）照常在无插件时跑。</p>
 */
const PLUGIN_SOURCE_DIR = resolve(process.cwd(), '../plugins/liquid-glass-theme');
const runWithPlugin = (name: string, fn: () => unknown) => {
  const runner = existsSync(PLUGIN_SOURCE_DIR) ? test : test.skip;
  runner(name, fn);
};

runWithPlugin('液态玻璃主题包插件可安装、应用注入整套样式/槽位/设置页 Tab、实时调参并完整卸载回收', async () => {
  tempRoot = mkdtempSync(join(tmpdir(), 'lx-liquid-glass-'));
  const pluginSourceDir = PLUGIN_SOURCE_DIR;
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
  assert.equal(host.plugins.value[0]?.active, true, host.plugins.value[0]?.error);
  assert.equal(env.styleNodes.length, 1);

  const initialOverrides = globalThemeService.getSnapshot().overrides;
  assert.equal(initialOverrides['canvas'], '#070b14');
  assert.equal(initialOverrides['material-shell-backdrop'], 'blur(20px) saturate(175%)');
  assert.equal(initialOverrides['material-shell-radius'], '22px');
  assert.match(initialOverrides['surface-sidebar'] ?? '', /^rgba\(/);

  // 表面令牌在暗色与亮色两态都必须折算成不透明 color-mix，不得带 alpha
  for (const scheme of ['dark', 'light'] as const) {
    globalThemeService.setPreference(scheme);
    const snap = globalThemeService.getSnapshot().overrides;
    for (const token of ['surface', 'surface-elevated', 'surface-sunken', 'canvas-subtle']) {
      const value = snap[token] ?? '';
      assert.doesNotMatch(value, /rgba\(|\/\s*0?\.\d+\s*\)/, `${scheme} 态 ${token} 不能带 alpha：${value}`);
      assert.match(value, /^color-mix\(in srgb,/, `${scheme} 态 ${token} 应折算成不透明实色：${value}`);
    }
  }
  globalThemeService.setPreference('dark');

  // 自有样式来自 dist/index.css（CSS Modules 哈希类名，插件不再自己挂 <style>）
  const ownCss = env.styleNodes[0]?.textContent ?? '';
  assert.match(env.styleNodes[0]?.attrs['data-lx-plugin'] ?? '', /^liquid-glass-theme$/);
  assert.doesNotMatch(ownCss, /!important/);
  assert.doesNotMatch(ownCss, /--lx-[a-z0-9-]+\s*:/);
  assert.doesNotMatch(ownCss, /\[data-slot=/);
  // 类名必须是哈希形态：出现 .lx-lg-* 说明 CSS Modules 没生效，插件会污染宿主
  assert.doesNotMatch(ownCss, /\.lx-lg-/);
  const hashedRule = (local: string) => new RegExp(`\\.lx-[\\w-]*${local}[\\w-]*\\s*\\{`);
  // 气泡高光走 `--lg-bubble`（构建期资产内联成 data URL，由插件按配置挂在根元素上）
  assert.match(ownCss, /\.lx-[\w-]*ornamentBubble[\w-]*\s*\{[^}]*background-image:\s*var\(--lg-bubble/);
  assert.match(ownCss, hashedRule('popoverPreview'));
  assert.match(ownCss, /\.lx-[\w-]*popoverPreview[\w-]*\s*\{[^}]*background:\s*var\(--lx-popover-surface\)/);
  assert.match(ownCss, /\.lx-[\w-]*tabs[\w-]*\s*\{[^}]*display:\s*inline-flex/);
  assert.match(ownCss, /\.lx-[\w-]*tabActive[\w-]*\s*\{[^}]*background:\s*var\(--lx-accent-soft\)/);
  // 输入舱与设置弹窗共用 `--lx-canvas`：明暗两态靠令牌翻转，不再需要 html.dark 选择器
  assert.match(ownCss, /color-mix\(in srgb,\s*var\(--lx-canvas\)\s*var\(--lg-input-alpha\)/);
  assert.match(ownCss, /color-mix\(in srgb,\s*var\(--lx-canvas\)\s*var\(--lg-modal-alpha\)/);
  assert.doesNotMatch(ownCss, /html\.dark|html:not\(\.dark\)/);
  // 气泡资源在构建期已内联进 JS，运行时不再读 read-asset
  const entrySource = readEntrySource(tempRoot, 'liquid-glass-theme').source;
  assert.match(entrySource, /data:image\/svg\+xml/);
  assert.ok(globalSlotRegistry.listEntries('conversation.input.shell').some(e => e.key === 'liquid-glass-theme/glass-shell'));
  assert.ok(globalSlotRegistry.listEntries('settings.modal.shell').some(e => e.key === 'liquid-glass-theme/settings-glass-shell'));
  assert.ok(globalSlotRegistry.listEntries('conversation.input.ornament').some(e => e.key === 'liquid-glass-theme/bubble-ornament'));

  // 槽位组件真实挂载且可渲染 VNode
  const bgSlot = host.pluginSlots.background.surface as unknown as { render?: () => VNode };
  assert.ok(bgSlot?.render);
  const bgVnode = bgSlot.render();
  assert.match(String(bgVnode.props?.class ?? ''), /lx-surface-module-aurora-/);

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

  const renderPanel = () => collectVNodes(panelComp.render());
  const openTab = (tab: string) => {
    const tabButton = renderPanel().find(n => n.props?.['data-lg-tab'] === tab);
    assert.ok(tabButton, `缺少内部 tab：${tab}`);
    (tabButton.props?.onClick as () => void)();
  };
  const findControl = (tab: string, match: (node: VNode) => boolean) => {
    openTab(tab);
    return renderPanel().find(match);
  };

  const auroraSwatch = findControl('appearance', n => n.props?.['data-lg-palette'] === 'aurora');
  const blurSlider = findControl('appearance', n => n.props?.type === 'range' && n.props?.max === 36);
  const opacitySlider = findControl('appearance', n => n.props?.type === 'range' && n.props?.max === 92);
  const auroraToggle = findControl('background', n => n.props?.['data-lg-toggle'] === 'auroraBg');
  assert.ok(auroraSwatch && blurSlider && opacitySlider && auroraToggle);

  // 每个覆盖组件都有独立 tab，没选中的页不渲染控件，别又退回一条长卷轴
  for (const tabId of ['appearance', 'sidebar', 'input', 'bubbles', 'checklist', 'backgroundTasks', 'modal', 'background', 'font', 'popover']) {
    openTab(tabId);
    assert.ok(renderPanel().some(n => n.props?.['data-lg-tab'] === tabId), `缺少组件 tab：${tabId}`);
  }
  openTab('appearance');
  const appearanceNodes = renderPanel();
  assert.ok(appearanceNodes.some(n => n.props?.['data-lg-tab'] === 'appearance'));
  assert.equal(appearanceNodes.some(n => n.props?.['data-lg-toggle'] === 'auroraBg'), false);
  assert.equal(appearanceNodes.some(n => n.props?.['data-lg-popover-tint'] !== undefined), false);
  openTab('sidebar');
  assert.ok(renderPanel().some(n => n.props?.['data-lg-toggle'] === 'glassSidebar'));
  assert.equal(renderPanel().some(n => n.props?.['data-lg-palette'] !== undefined), false);

  (auroraSwatch.props?.onClick as () => void)();
  (blurSlider.props?.onInput as (e: { target: { value: string } }) => void)({ target: { value: '32' } });
  (opacitySlider.props?.onInput as (e: { target: { value: string } }) => void)({ target: { value: '45' } });
  (auroraToggle.props?.onClick as () => void)();

  assert.equal(env.styleNodes.length, 1);
  assert.match(env.styleNodes[0]?.textContent ?? '', /--border-glow-bg:\s*transparent/);
  // 配置驱动的值走根元素上的 --lg-* 变量：模糊 32px、透明度 45% 折算成 20%/40%
  const panelVars = () => ((panelComp.render() as VNode).props?.style ?? {}) as Record<string, string>;
  assert.equal(panelVars()['--lg-blur'], '32px');
  assert.equal(panelVars()['--lg-input-alpha'], '20%');
  assert.equal(panelVars()['--lg-modal-alpha'], '40%');
  assert.equal(panelVars()['--lg-orb-a'], 'rgba(167, 139, 250, 0.30)');
  const updatedOverrides = globalThemeService.getSnapshot().overrides;
  assert.equal(updatedOverrides['canvas'], '#0a0816');
  assert.match(updatedOverrides['material-shell-backdrop'] ?? '', /^blur\(32px\)/);
  assert.equal(host.pluginSlots.background.surface, undefined);

  // 拉到 0% 不透明度与 0px 模糊半径时，无强制下限兜底，可达到全透明无模糊；但浮层独立保持高遮挡
  (blurSlider.props?.onInput as (e: { target: { value: string } }) => void)({ target: { value: '0' } });
  (opacitySlider.props?.onInput as (e: { target: { value: string } }) => void)({ target: { value: '0' } });
  assert.equal(panelVars()['--lg-blur'], '0px');
  assert.equal(panelVars()['--lg-input-alpha'], '0%');
  assert.equal(panelVars()['--lg-modal-alpha'], '0%');
  assert.match(globalThemeService.getSnapshot().overrides['material-chrome-backdrop'] ?? '', /^blur\(0px\)/);
  assert.equal(globalThemeService.getSnapshot().overrides['surface-sidebar'], 'rgba(12, 18, 34, 0.00)');
  assert.equal(globalThemeService.getSnapshot().overrides['popover-surface'], 'rgba(12, 18, 34, 0.90)');
  // 单独调节浮层不透明度
  const popoverOpacitySlider = findControl('popover', n => n.props?.['data-lg-popover-range'] === 'opacity');
  assert.ok(popoverOpacitySlider);
  (popoverOpacitySlider.props?.onInput as (e: { target: { value: string } }) => void)({ target: { value: '75' } });
  assert.equal(globalThemeService.getSnapshot().overrides['popover-surface'], 'rgba(12, 18, 34, 0.75)');
  // 浮层底色可调：深/浅两套各自独立换算成 popover-surface 的 rgba
  const darkTintInput = findControl('popover', n => n.props?.['data-lg-popover-tint'] === 'dark');
  const lightTintInput = findControl('popover', n => n.props?.['data-lg-popover-tint'] === 'light');
  assert.ok(darkTintInput && lightTintInput);
  (darkTintInput.props?.onInput as (e: { target: { value: string } }) => void)({ target: { value: '#20304a' } });
  assert.equal(globalThemeService.getSnapshot().overrides['popover-surface'], 'rgba(32, 48, 74, 0.75)');
  globalThemeService.setPreference('light');
  // 亮色侧不被深色改动串味
  assert.equal(globalThemeService.getSnapshot().overrides['popover-surface'], 'rgba(255, 255, 255, 0.75)');
  (lightTintInput.props?.onInput as (e: { target: { value: string } }) => void)({ target: { value: '#eef4ff' } });
  assert.equal(globalThemeService.getSnapshot().overrides['popover-surface'], 'rgba(238, 244, 255, 0.75)');
  globalThemeService.setPreference('dark');
  const tintResetButton = findControl('popover', n => n.props?.['data-lg-popover-tint'] === 'reset');
  assert.ok(tintResetButton);
  (tintResetButton.props?.onClick as () => void)();
  assert.equal(globalThemeService.getSnapshot().overrides['popover-surface'], 'rgba(12, 18, 34, 0.75)');
  // 浮层字体颜色可调：深/浅两套各自独立覆盖 popover-ink，互不串味并支持重置
  assert.equal(globalThemeService.getSnapshot().overrides['popover-ink'], '#ffffff');
  const darkTextInput = findControl('popover', n => n.props?.['data-lg-popover-text'] === 'dark');
  const lightTextInput = findControl('popover', n => n.props?.['data-lg-popover-text'] === 'light');
  assert.ok(darkTextInput && lightTextInput);
  (darkTextInput.props?.onInput as (e: { target: { value: string } }) => void)({ target: { value: '#e0f2fe' } });
  assert.equal(globalThemeService.getSnapshot().overrides['popover-ink'], '#e0f2fe');
  globalThemeService.setPreference('light');
  assert.equal(globalThemeService.getSnapshot().overrides['popover-ink'], '#101828');
  (lightTextInput.props?.onInput as (e: { target: { value: string } }) => void)({ target: { value: '#1e293b' } });
  assert.equal(globalThemeService.getSnapshot().overrides['popover-ink'], '#1e293b');
  globalThemeService.setPreference('dark');
  const textResetButton = findControl('popover', n => n.props?.['data-lg-popover-text'] === 'reset');
  assert.ok(textResetButton);
  (textResetButton.props?.onClick as () => void)();
  assert.equal(globalThemeService.getSnapshot().overrides['popover-ink'], '#ffffff');

  // 任务列表与后台任务独立材质与字体设置
  const checklistOpacity = findControl('checklist', n => n.props?.['data-lg-checklist-range'] === 'opacity');
  const checklistTextDark = findControl('checklist', n => n.props?.['data-lg-checklist-text'] === 'dark');
  assert.ok(checklistOpacity && checklistTextDark);
  (checklistOpacity.props?.onInput as (e: { target: { value: string } }) => void)({ target: { value: '60' } });
  (checklistTextDark.props?.onInput as (e: { target: { value: string } }) => void)({ target: { value: '#7dd3fc' } });
  assert.equal(globalThemeService.getSnapshot().overrides['checklist-surface'], 'rgba(12, 18, 34, 0.60)');
  assert.equal(globalThemeService.getSnapshot().overrides['checklist-ink'], '#7dd3fc');
  assert.match(globalThemeService.getSnapshot().overrides['material-checklist-backdrop'] ?? '', /^blur\(16px\)/);

  const bgTaskTintLight = findControl('backgroundTasks', n => n.props?.['data-lg-bgtask-tint'] === 'light');
  const bgTaskTextLight = findControl('backgroundTasks', n => n.props?.['data-lg-bgtask-text'] === 'light');
  assert.ok(bgTaskTintLight && bgTaskTextLight);
  (bgTaskTintLight.props?.onInput as (e: { target: { value: string } }) => void)({ target: { value: '#e0f2fe' } });
  (bgTaskTextLight.props?.onInput as (e: { target: { value: string } }) => void)({ target: { value: '#0f172a' } });
  globalThemeService.setPreference('light');
  assert.equal(globalThemeService.getSnapshot().overrides['background-task-surface'], 'rgba(224, 242, 254, 0.84)');
  assert.equal(globalThemeService.getSnapshot().overrides['background-task-ink'], '#0f172a');
  globalThemeService.setPreference('dark');
  // 浮层阴影令牌的覆盖必须带镜面内高光（宿主浮层真的在消费它，不再是空转的死令牌）
  assert.match(
    globalThemeService.getSnapshot().overrides['material-popover-elevation'] ?? '',
    /inset 0 1px 0 rgba\(255, 255, 255, 0\.22\)/,
  );
  const specularToggle = findControl('appearance', n => n.props?.['data-lg-toggle'] === 'specular');
  assert.ok(specularToggle);
  (specularToggle.props?.onClick as () => void)();
  assert.doesNotMatch(
    globalThemeService.getSnapshot().overrides['material-popover-elevation'] ?? '',
    /inset/,
  );
  (specularToggle.props?.onClick as () => void)();
  // 恢复 32px 以供后续断言
  (blurSlider.props?.onInput as (e: { target: { value: string } }) => void)({ target: { value: '32' } });

  // 气泡装饰可单独关掉：关掉后 HOC 装饰槽位立即卸载，而不是留个不可见壳子
  const clickOrnamentToggle = () => {
    const toggle = findControl('input', n => n.props?.['data-lg-toggle'] === 'inputOrnament');
    assert.ok(toggle);
    (toggle.props?.onClick as () => void)();
  };
  clickOrnamentToggle();
  assert.equal(globalSlotRegistry.listEntries('conversation.input.ornament').length, 0);
  clickOrnamentToggle();
  assert.equal(globalSlotRegistry.listEntries('conversation.input.ornament').length, 1);

  const savedRaw = env.storageMap.get('lx_plugin_data:liquid-glass-theme:config');
  assert.ok(savedRaw);
  const saved = JSON.parse(savedRaw) as { palette: string; blurPx: number; auroraBg: boolean };
  assert.equal(saved.palette, 'aurora');
  assert.equal(saved.blurPx, 32);
  assert.equal(saved.auroraBg, false);

  // 开启「全界面透视玻璃」后，卡片/面板/输入框承载面切换为半透明磨砂色
  const translucentToggle = findControl('appearance', n => n.props?.['data-lg-toggle'] === 'translucentSurfaces');
  assert.ok(translucentToggle);
  (translucentToggle.props?.onClick as () => void)();
  const translucentOverrides = globalThemeService.getSnapshot().overrides;
  assert.match(translucentOverrides['surface'] ?? '', /^rgba\(/);
  assert.match(translucentOverrides['surface-elevated'] ?? '', /^rgba\(/);
  assert.match(translucentOverrides['panel-surface'] ?? '', /^rgba\(/);
  assert.match(translucentOverrides['material-panel-backdrop'] ?? '', /^blur\(32px\)/);

  // 各组件独立字体设置：sidebar / input / bubbles / modal 各自拥有独立的字号与颜色调节，互不强行绑定
  for (const prefix of ['sidebar', 'input', 'bubbles', 'modal']) {
    const sizeSlider = findControl(prefix, n => n.props?.[`data-lg-${prefix}-font-range`] === 'size');
    const colorInput = findControl(prefix, n => n.props?.[`data-lg-${prefix}-font-color`] === 'dark');
    assert.ok(sizeSlider && colorInput, `组件 ${prefix} 缺少独立字体设置控件`);
  }
  const bubblesSize = findControl('bubbles', n => n.props?.['data-lg-bubbles-font-range'] === 'size');
  const bubblesColor = findControl('bubbles', n => n.props?.['data-lg-bubbles-font-color'] === 'dark');
  (bubblesSize!.props?.onInput as (e: { target: { value: string } }) => void)({ target: { value: '16' } });
  (bubblesColor!.props?.onInput as (e: { target: { value: string } }) => void)({ target: { value: '#abcdef' } });
  const bubbleOverrides = globalThemeService.getSnapshot().overrides;
  assert.equal(bubbleOverrides['user-bubble-ink'], '#abcdef');
  assert.equal(bubbleOverrides['delegate-ink'], '#abcdef');

  // 开启「全局字体颜色覆盖」并设置浅色主文字，自动覆盖 text-primary 与深色半透明承载面
  const primaryColorInput = findControl('font', n => n.props?.['data-lg-color'] === 'primary');
  assert.ok(primaryColorInput);
  (primaryColorInput.props?.onInput as (e: { target: { value: string } }) => void)({ target: { value: '#ff6699' } });
  const fontOverrides = globalThemeService.getSnapshot().overrides;
  assert.equal(fontOverrides['text-primary'], '#ff6699');
  assert.match(fontOverrides['surface'] ?? '', /^rgba\(15, 23, 42/);

  // 停用后全部样式、槽位与设置页 Tab 彻底回收
  await togglePlugin('liquid-glass-theme');
  assert.equal(host.plugins.value[0]?.active, false);
  assert.equal(env.styleNodes.length, 0);
  assert.equal(globalThemeService.getSnapshot().overrides['canvas'], undefined);
  assert.equal(globalSlotRegistry.listEntries('conversation.input.ornament').length, 0);
  assert.equal(host.pluginSlots.background.surface, undefined);
  assert.equal(host.pluginSlots.chatInput.contextUsage, undefined);
  assert.equal(host.settingsTabs.length, 0);
});

test('宿主保留输入外壳与浮层的插件语义锚点', () => {
  const inputArea = readFileSync(resolve(process.cwd(), 'src/components/chat/ChatInputArea.vue'), 'utf8');
  assert.match(inputArea, /data-slot="chat-input-shell"/);
  // 外壳底色必须是可被主题包覆盖的令牌（原断言盯的是从未定义过的 --lx-input-surface 幽灵令牌）
  assert.match(inputArea, /:background-color="'var\(--lx-canvas\)'"/);
  // 插件的玻璃只作用在点名锚点上：菜单类浮层不在其列，靠这些锚点才能确认「没有误伤」
  for (const slot of ['chat-input-command-menu', 'chat-input-agent-menu']) {
    assert.match(inputArea, new RegExp(`data-slot="${slot}"`), `ChatInputArea 缺浮层锚点：${slot}`);
  }
  // 思考强度整块已抽成槽位 conversation.input.effort 的默认实现，浮层锚点跟着控件走
  const effortControl = readFileSync(
    resolve(process.cwd(), 'src/components/chat/ChatInputEffortControl.vue'),
    'utf8',
  );
  assert.match(effortControl, /data-slot="chat-input-effort-menu"/, '思考强度控件缺浮层锚点');
  assert.match(effortControl, /data-slot="chat-input-effort-trigger"/, '思考强度控件缺触发器锚点');

  const accessMenu = readFileSync(resolve(process.cwd(), 'src/components/chat/ChatInputAccessMenu.vue'), 'utf8');
  assert.match(accessMenu, /data-slot="chat-input-access-menu"/);

  const plusMenu = readFileSync(resolve(process.cwd(), 'src/components/chat/ChatInputPlusMenu.vue'), 'utf8');
  assert.match(plusMenu, /data-slot="chat-input-plus-menu"/);
  assert.equal((plusMenu.match(/data-slot="chat-input-plus-submenu"/g) ?? []).length, 5,
    '二级浮层数量：原本 6 个分组里有一个只包一个按钮的伪浮层（添加文件），已改为直动作条目');

  const usage = readFileSync(resolve(process.cwd(), 'src/components/chat/ChatInputContextUsage.vue'), 'utf8');
  assert.match(usage, /data-slot="chat-input-usage-tip"/);

  // 「本轮用量」是顶层级 popover，不在任何祖先容器的裁切范围内，必须挂浮层材质入口
  const usagePopover = readFileSync(resolve(process.cwd(), 'src/components/chat/TokenUsagePopover.vue'), 'utf8');
  assert.match(usagePopover, /class="usage-card lx-material-popover"/);

  // 浮层材质必须真消费三个令牌（阴影/底色/模糊），否则插件覆盖 material-popover-* 等于空转。
  // 逐个消费方的清单在 tests/popoverMaterial.test.cjs 里维护，这里只验证「入口真的连着令牌」。
  const styleCss = readFileSync(resolve(process.cwd(), 'src/style.css'), 'utf8');
  const materialBlock = styleCss.slice(
    styleCss.indexOf('@utility lx-material-popover {'),
    styleCss.indexOf('}', styleCss.indexOf('@utility lx-material-popover {')),
  );
  assert.match(materialBlock, /background:\s*var\(--lx-popover-surface\)/);
  assert.match(materialBlock, /color:\s*var\(--lx-popover-ink\)/);
  assert.match(materialBlock, /backdrop-filter:\s*var\(--lx-material-popover-backdrop/);
  assert.match(materialBlock, /box-shadow:\s*var\(--lx-material-popover-elevation\)/);

  const contextMenu = readFileSync(resolve(process.cwd(), 'src/components/common/ContextMenu.vue'), 'utf8');
  assert.match(contextMenu, /data-slot="context-menu"/);

  const select = readFileSync(resolve(process.cwd(), 'src/components/common/LxSelect.vue'), 'utf8');
  assert.match(select, /data-slot="select-menu"/);

  // 两个全局下拉菜单同样走同一个浮层材质入口
  assert.match(contextMenu, /lx-material-popover/);
  assert.match(select, /lx-material-popover/);

  // 触发器不是浮层，必须继续用表面令牌，别被串味
  assert.match(select, /'--gs-surface': 'var\(--lx-surface\)'/);

  const sidebar = readFileSync(resolve(process.cwd(), 'src/components/chat/Sidebar.vue'), 'utf8');
  // 一级入口按钮组：新建会话与定时任务各一处，整宽居中；Logo 行已改纯展示，不再是入口。
  assert.equal((sidebar.match(/data-slot="sidebar-new-session"/g) ?? []).length, 1);
  assert.equal((sidebar.match(/data-slot="sidebar-scheduled-tasks"/g) ?? []).length, 1);
  assert.match(sidebar, /data-slot="sidebar-filter-input"/);

  const workspaceTree = readFileSync(resolve(process.cwd(), 'src/components/chat/SidebarWorkspaceTree.vue'), 'utf8');
  assert.equal((workspaceTree.match(/data-slot="workspace-row"/g) ?? []).length, 2);
  assert.equal((workspaceTree.match(/:data-active="isWorkspaceActive\(group\.workspace\)/g) ?? []).length, 2);
  assert.equal((workspaceTree.match(/data-slot="tree-menu"/g) ?? []).length, 2);

  const dropdown = readFileSync(resolve(process.cwd(), 'src/components/chat/ProjectDropdown.vue'), 'utf8');
  assert.match(dropdown, /data-slot="project-selector-trigger"/);
  assert.match(dropdown, /data-slot="project-selector-menu"/);

  // 流式与思考文字统一使用 text-lx-primary-soft 与 --lx-font-size-* 令牌，避免过程文字与终态正文颜色/字号割裂
  const mdRenderer = readFileSync(resolve(process.cwd(), 'src/components/chat/MarkdownRenderer.vue'), 'utf8');
  assert.equal(mdRenderer.includes('text-lx-faint'), false, 'MarkdownRenderer 思考/过程文字不应使用过弱的 text-lx-faint');
  assert.match(mdRenderer, /text-lx-primary-soft/);
  assert.match(mdRenderer, /text-lx-fs-xl/);
});

/**
 * 插件的生效范围必须收敛在「点名锚点」上：侧栏、输入外壳、气泡、以及几个明确的卡片。
 * 断言位置见主用例（同一个 CSS 作用域），这里只留标题说明为什么不能放开。
 */
