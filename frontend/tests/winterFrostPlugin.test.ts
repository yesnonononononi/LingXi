import assert from 'node:assert/strict';
import {copyFileSync, mkdtempSync, readFileSync, rmSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {basename, join, resolve} from 'node:path';
import {pathToFileURL} from 'node:url';
import {after, test} from 'node:test';
import type {VNode} from 'vue';
import * as Vue from 'vue';
import {listPackablePlugins} from '../scripts/pack-plugins.mjs';

/**
 * 冬日霜雪（winter-frost）内置插件守卫。
 *
 * <p>直接加载构建产物 `dist/index.js` 与 `dist/index.css`，验证清单身份、
 * 四大槽位（输入舱、侧边栏、消息区两侧背景、设置弹窗）装配、明暗双态变量、
 * 侧栏折叠联动、多实例 SVG ID 隔离及容器查询/减少动效门禁。</p>
 */

const REPO_ROOT = resolve(process.cwd(), '..');
const PLUGIN_DIR = join(REPO_ROOT, 'plugins', 'winter-frost');
const tempDirs: string[] = [];

after(() => {
  for (const dir of tempDirs) rmSync(dir, {recursive: true, force: true});
});

interface SlotComponent {
  name?: string;
  setup?: (
    props: Record<string, unknown>,
    ctx: {slots: {default?: () => unknown}},
  ) => () => VNode | null;
}

interface RecordedSlot {
  readonly name: string;
  readonly key: string;
  readonly component: SlotComponent;
}

interface BuiltFrostPlugin {
  apply: (ctx: unknown) => () => void;
  default?: (ctx: unknown) => () => void;
}

async function loadBuiltPlugin(): Promise<BuiltFrostPlugin> {
  (globalThis as unknown as {LingXi: unknown}).LingXi = {vue: Vue};
  const dir = mkdtempSync(join(tmpdir(), 'lx-winter-frost-'));
  tempDirs.push(dir);
  const target = join(dir, 'index.mjs');
  copyFileSync(join(PLUGIN_DIR, 'dist', 'index.js'), target);
  return (await import(pathToFileURL(target).href)) as unknown as BuiltFrostPlugin;
}

function collectVNodes(root: unknown, out: VNode[] = []): VNode[] {
  if (Array.isArray(root)) {
    for (const item of root) collectVNodes(item, out);
    return out;
  }
  if (!root || typeof root !== 'object') return out;
  const vnode = root as VNode;
  if ('type' in vnode) out.push(vnode);
  if (Array.isArray(vnode.children)) {
    collectVNodes(vnode.children, out);
  }
  return out;
}

function createCtxStub(options?: {
  reducedMotion?: boolean;
  scheme?: 'dark' | 'light';
}) {
  const slots: RecordedSlot[] = [];
  const disposers: string[] = [];
  let scheme = options?.scheme ?? 'dark';
  const themeListeners = new Set<(snapshot: {scheme: string}) => void>();

  const ctx = {
    slots: {
      contribute: (name: string, item: {key: string; component: SlotComponent}) => {
        slots.push({...item, name});
        return () => disposers.push(`slot:${name}:${item.key}`);
      },
    },
    theme: {
      getSnapshot: () => ({scheme}),
      subscribe: (listener: (snapshot: {scheme: string}) => void) => {
        themeListeners.add(listener);
        return () => {
          themeListeners.delete(listener);
          disposers.push('theme:unsubscribe');
        };
      },
    },
    system: {
      prefersReducedMotion: async () => options?.reducedMotion ?? false,
    },
  };

  const emitScheme = (next: 'dark' | 'light') => {
    scheme = next;
    for (const listener of themeListeners) listener({scheme: next});
  };

  return {ctx, slots, disposers, themeListeners, emitScheme};
}

test('manifest 声明 builtin: true 并被内置打包列表收录', () => {
  const manifest = JSON.parse(readFileSync(join(PLUGIN_DIR, 'manifest.json'), 'utf8')) as {
    schemaVersion: number;
    id: string;
    builtin?: boolean;
    frontend?: {main?: string; styles?: string};
  };
  assert.equal(manifest.schemaVersion, 3);
  assert.equal(manifest.id, 'winter-frost');
  assert.equal(manifest.builtin, true);
  assert.equal(manifest.frontend?.main, 'dist/index.js');
  assert.equal(manifest.frontend?.styles, 'dist/index.css');

  const packableIds = listPackablePlugins().map(dir => basename(dir));
  assert.ok(packableIds.includes('winter-frost'), 'winter-frost 必须进入 builtin 打包清单');
});

test('dist/index.css 遵守容器查询、prefers-reduced-motion 与插件样式契约', () => {
  const css = readFileSync(join(PLUGIN_DIR, 'dist', 'index.css'), 'utf8');
  assert.match(css, /@media\(prefers-reduced-motion:no-preference\)/);
  assert.match(css, /@container\s*\(min-width:\s*64px\)/);
  assert.match(css, /@container\s*\(min-width:\s*140px\)/);
  assert.equal(/!important/.test(css), false);
  assert.equal(/--lx-[\w-]+\s*:/.test(css), false);
  assert.equal(/wf-drift-grow/.test(css), false, '雪堆不应保留时间维度生长关键帧');
});

test('apply 装配四大区域槽位，支持明暗联动、侧栏折叠同步与完整回收', async () => {
  const mod = await loadBuiltPlugin();
  assert.equal(typeof mod.apply, 'function');
  const stub = createCtxStub({scheme: 'dark'});

  const dispose = mod.apply(stub.ctx);
  assert.equal(stub.slots.length, 4);
  assert.deepEqual(
    stub.slots.map(item => item.name),
    [
      'conversation.input.ornament',
      'conversation.sidebar.surface',
      'app.background.surface',
      'settings.modal.shell',
    ],
  );

  const inputSlot = stub.slots[0]!;
  const sidebarSlot = stub.slots[1]!;
  const bgSlot = stub.slots[2]!;
  const modalSlot = stub.slots[3]!;

  // 1. 输入框：深浅态、多实例 SVG ID 隔离与收敛对角
  const darkInputRender = inputSlot.component.setup!(
    {isDark: true},
    {slots: {default: () => Vue.h('div', {'data-testid': 'inner-input-slot'}, 'chat-input')}},
  );
  const darkInputTree = darkInputRender()!;
  const darkInputNodes = collectVNodes(darkInputTree);
  assert.equal((darkInputTree.props?.style as Record<string, string>)['--wf-frost-blend'], 'screen');
  assert.ok(darkInputNodes.some(n => n.props?.['data-testid'] === 'inner-input-slot'));
  assert.ok(darkInputNodes.some(n => n.props?.['data-wf-snow'] === 'true'));
  const darkSnowCap = darkInputNodes.find(n => n.props?.['data-wf-cap'] === 'true');
  assert.ok(darkSnowCap);
  assert.equal((darkSnowCap.props?.style as Record<string, string>)['--wf-cap-scale'], '0.24');
  const darkCapNodes = collectVNodes(darkSnowCap);
  assert.equal(
    darkCapNodes.filter(n => n.type === 'svg').length,
    1,
    '顶部积雪堆应为单层致密凹凸雪檐 SVG',
  );
  assert.ok(
    darkCapNodes.some(n => n.type === 'path' && typeof n.props?.fill === 'string' && n.props.fill.startsWith('url(#')),
    '顶部积雪堆必须包含渐变填充路径',
  );
  assert.ok(
    darkCapNodes.some(n => n.type === 'path' && n.props?.stroke === 'var(--wf-cap-crest)'),
    '顶部积雪堆必须包含顶缘高光脊线路径',
  );
  assert.ok(darkInputNodes.some(n => n.props?.['data-wf-corner'] === 'top-right'));
  assert.ok(darkInputNodes.some(n => n.props?.['data-wf-corner'] === 'bottom-left'));
  assert.ok(darkInputNodes.some(n => n.type === 'polygon'), '角落冰裂必须包含半透明冰片切面 polygon');
  assert.ok(
    darkInputNodes.some(n => n.type === 'path' && n.props?.stroke === 'var(--wf-crack-specular)'),
    '角落冰裂必须包含受光亮棱路径',
  );

  const lightInputRender = inputSlot.component.setup!(
    {isDark: false},
    {slots: {default: () => Vue.h('div', {'data-testid': 'inner-input-slot-2'}, 'side-input')}},
  );
  const lightInputTree = lightInputRender()!;
  const lightInputNodes = collectVNodes(lightInputTree);
  assert.equal((lightInputTree.props?.style as Record<string, string>)['--wf-frost-blend'], 'multiply');

  const darkGradIds = new Set(
    darkInputNodes
      .filter(n => (n.type === 'radialGradient' || n.type === 'linearGradient') && typeof n.props?.id === 'string')
      .map(n => n.props!.id as string),
  );
  const lightGradIds = new Set(
    lightInputNodes
      .filter(n => (n.type === 'radialGradient' || n.type === 'linearGradient') && typeof n.props?.id === 'string')
      .map(n => n.props!.id as string),
  );
  assert.ok(darkGradIds.size >= 5);
  for (const id of darkGradIds) {
    assert.equal(lightGradIds.has(id), false, `多实例 SVG 渐变 ID 发生碰撞: ${id}`);
  }

  // 2. 侧边栏 + 3. 消息区两侧背景联动
  const sidebarProps = Vue.reactive({isCollapsed: false, isDark: true});
  const sidebarRender = sidebarSlot.component.setup!(
    sidebarProps,
    {slots: {default: () => Vue.h('div', {'data-testid': 'inner-sidebar'}, 'sidebar')}},
  );
  const bgRender = bgSlot.component.setup!({}, {slots: {}});

  const sidebarTree = sidebarRender()!;
  const sidebarNodes = collectVNodes(sidebarTree);
  assert.ok(sidebarNodes.some(n => n.props?.['data-testid'] === 'inner-sidebar'), '侧边栏内容必须完整保留');
  assert.ok(sidebarNodes.some(n => n.props?.['data-wf-sidebar-decor'] === 'true'));
  assert.ok(sidebarNodes.some(n => n.props?.['data-wf-sidebar-top-snow'] === 'true'));
  assert.ok(sidebarNodes.some(n => n.props?.['data-wf-sidebar-corner'] === 'top-right'));
  assert.ok(sidebarNodes.some(n => n.props?.['data-wf-sidebar-crystal'] === 'true'));
  assert.ok(sidebarNodes.some(n => n.props?.['data-wf-sidebar-corner'] === 'bottom-left'));
  assert.equal(sidebarTree.props?.['data-wf-collapsed'], 'false');

  const bgTreeExpanded = bgRender()!;
  const bgNodes = collectVNodes(bgTreeExpanded);
  assert.equal((bgTreeExpanded.props?.style as Record<string, string>)['--wf-sidebar-w'], '256px');
  assert.equal((bgTreeExpanded.props?.style as Record<string, string>)['--wf-frost-blend'], 'screen');
  const leftFlank = bgNodes.find(n => n.props?.['data-wf-flank'] === 'left');
  const centerVoid = bgNodes.find(n => n.props?.['data-wf-center-void'] === 'true');
  const rightFlank = bgNodes.find(n => n.props?.['data-wf-flank'] === 'right');
  assert.ok(leftFlank && centerVoid && rightFlank, '背景层必须具备左右两侧与中央留空三栏结构');
  assert.equal(centerVoid.children ?? null, null, '中央消息区轨道必须完全留空');

  // 折叠侧栏与切换明暗主题
  sidebarProps.isCollapsed = true;
  await Vue.nextTick();
  const collapsedSidebarTree = sidebarRender()!;
  const collapsedSidebarNodes = collectVNodes(collapsedSidebarTree);
  assert.equal(collapsedSidebarTree.props?.['data-wf-collapsed'], 'true');
  assert.ok(collapsedSidebarNodes.some(n => n.props?.['data-wf-sidebar-decor'] === 'true'));
  assert.ok(collapsedSidebarNodes.some(n => n.props?.['data-wf-sidebar-corner'] === 'bottom-left'));
  assert.equal(collapsedSidebarNodes.some(n => n.props?.['data-wf-sidebar-corner'] === 'top-right'), false);
  assert.equal(collapsedSidebarNodes.some(n => n.props?.['data-wf-sidebar-top-snow'] === 'true'), false);
  assert.equal(collapsedSidebarNodes.some(n => n.props?.['data-wf-sidebar-crystal'] === 'true'), false);
  const bgTreeCollapsed = bgRender()!;
  // 收起归零：宿主侧栏收成 `w-0`（不是 64px 图标栏），留白会把最左缘露成一条裸底色竖带。
  assert.equal((bgTreeCollapsed.props?.style as Record<string, string>)['--wf-sidebar-w'], '0px');

  stub.emitScheme('light');
  const bgTreeLight = bgRender()!;
  assert.equal((bgTreeLight.props?.style as Record<string, string>)['--wf-frost-blend'], 'multiply');

  // 4. 设置页弹窗壳
  const modalRender = modalSlot.component.setup!(
    {isDark: true, activeTab: 'general', panelClass: 'dialog'},
    {slots: {default: () => Vue.h('div', {'data-testid': 'inner-settings-dialog'}, 'settings')}},
  );
  const modalNodes = collectVNodes(modalRender()!);
  assert.ok(modalNodes.some(n => n.props?.['data-testid'] === 'inner-settings-dialog'));
  assert.ok(modalNodes.some(n => n.props?.['data-wf-modal-snow'] === 'true'));
  assert.ok(modalNodes.some(n => n.props?.['data-wf-modal-cap'] === 'true'));
  assert.ok(modalNodes.some(n => n.props?.['data-wf-modal-corner'] === 'top-left'));
  assert.ok(modalNodes.some(n => n.props?.['data-wf-modal-corner'] === 'bottom-right'));

  // 不再渲染「隐藏飘雪」切换按钮
  assert.equal(darkInputNodes.some(n => n.props?.['data-wf-toggle'] === 'snow'), false);

  // 停用插件时回收全部四个槽位与主题订阅
  dispose();
  assert.equal(stub.themeListeners.size, 0);
  assert.deepEqual(stub.disposers, [
    'theme:unsubscribe',
    'slot:settings.modal.shell:winter-frost-settings-shell',
    'slot:app.background.surface:winter-frost-background',
    'slot:conversation.sidebar.surface:winter-frost-sidebar',
    'slot:conversation.input.ornament:winter-frost-ornament',
  ]);
});

test('prefersReducedMotion 返回 true 时标记静态雪层而不绑定下落动画参数', async () => {
  const mod = await loadBuiltPlugin();
  const stub = createCtxStub({reducedMotion: true});
  const dispose = mod.apply(stub.ctx);

  // 等待微任务中的 prefersReducedMotion Promise 回填
  await Promise.resolve();
  await Promise.resolve();

  const comp = stub.slots[0]!.component;
  const render = comp.setup!({isDark: true}, {slots: {default: () => Vue.h('div', null, 'input')}});
  const nodes = collectVNodes(render());
  const snowField = nodes.find(n => n.props?.['data-wf-snow'] === 'true');
  assert.equal(snowField?.props?.['data-reduced-motion'], 'true');
  const snowCap = nodes.find(n => n.props?.['data-wf-cap'] === 'true');
  assert.equal(snowCap?.props?.['data-reduced-motion'], 'true');

  const firstFlake = nodes.find(
    n => n.type === 'span' && n.props?.style && typeof (n.props.style as Record<string, string>)['--wf-x'] === 'string',
  );
  assert.ok(firstFlake);
  assert.equal((firstFlake.props!.style as Record<string, string>)['--wf-dur'], undefined);

  dispose();
});

test('输入框雪堆厚度随 contextUsageRatio 在 [0, 1] 线性变化并钳制异常值', async () => {
  const mod = await loadBuiltPlugin();
  const stub = createCtxStub({scheme: 'dark'});
  const dispose = mod.apply(stub.ctx);

  const inputSlot = stub.slots[0]!;
  const inputProps = Vue.reactive<{isDark: boolean; contextUsageRatio?: number}>({
    isDark: true,
    contextUsageRatio: 0,
  });
  const render = inputSlot.component.setup!(
    inputProps,
    {slots: {default: () => Vue.h('div', null, 'input')}},
  );

  const readCapScale = () => {
    const nodes = collectVNodes(render()!);
    const snowCap = nodes.find(n => n.props?.['data-wf-cap'] === 'true');
    assert.ok(snowCap);
    return {
      varScale: (snowCap.props?.style as Record<string, string>)['--wf-cap-scale'],
      attrScale: snowCap.props?.['data-wf-cap-scale'],
    };
  };

  assert.deepEqual(readCapScale(), {varScale: '0.24', attrScale: '0.24'});

  inputProps.contextUsageRatio = 0.5;
  await Vue.nextTick();
  assert.deepEqual(readCapScale(), {varScale: '0.62', attrScale: '0.62'});

  inputProps.contextUsageRatio = 1;
  await Vue.nextTick();
  assert.deepEqual(readCapScale(), {varScale: '1', attrScale: '1'});

  inputProps.contextUsageRatio = 1.6;
  await Vue.nextTick();
  assert.deepEqual(readCapScale(), {varScale: '1', attrScale: '1'});

  inputProps.contextUsageRatio = -0.3;
  await Vue.nextTick();
  assert.deepEqual(readCapScale(), {varScale: '0.24', attrScale: '0.24'});

  inputProps.contextUsageRatio = Number.NaN;
  await Vue.nextTick();
  assert.deepEqual(readCapScale(), {varScale: '0.24', attrScale: '0.24'});

  dispose();
});
