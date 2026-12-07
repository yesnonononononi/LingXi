import assert from 'node:assert/strict';
import {copyFileSync, existsSync, mkdtempSync, readdirSync, readFileSync, rmSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {join, resolve} from 'node:path';
import {pathToFileURL} from 'node:url';
import {after, test} from 'node:test';
import * as Vue from 'vue';

/**
 * 设计原型插件（P1/P2）的接线守卫。
 *
 * <p>跑的是**构建产物**而不是 `src/`：插件里带 `.vue`，tsx 解析不了 SFC，只有 dist 才是宿主真正
 * 加载的东西。所以这条用例同时兼任「产物真的能当 ESM 跑起来」的探针。</p>
 */

const PLUGIN_DIR = resolve(process.cwd(), '../plugins/design-prototype');
const tempDirs: string[] = [];

after(() => {
  for (const dir of tempDirs) rmSync(dir, {recursive: true, force: true});
});

/** 产物导出的宿主可见面：装配入口 + 画布打开口径。 */
interface BuiltPlugin {
  activate: (ctx: unknown) => () => void;
  openCanvas: (ctx: unknown, options?: {replaceKey?: string; fileName?: string; initialContent?: string}) => string;
}

/** 产物按 .mjs 复制一份再导入：仓库里没有 `"type": "module"`，直接 import `.js` 会被当 CJS 解析。 */
async function loadBuiltPlugin(): Promise<BuiltPlugin> {
  // 插件在模块顶层取宿主的 Vue / LxSelect，宿主启动顺序保证它们先登记；这里照同一顺序铺桩。
  (globalThis as unknown as {LingXi: unknown}).LingXi = {
    vue: Vue,
    components: {LxSelect: {name: 'LxSelectStub'}},
    i18n: {t: (key: string) => key},
  };
  const dir = mkdtempSync(join(tmpdir(), 'lx-design-plugin-'));
  tempDirs.push(dir);
  const target = join(dir, 'index.mjs');
  copyFileSync(join(PLUGIN_DIR, 'dist', 'index.js'), target);
  return (await import(pathToFileURL(target).href)) as unknown as BuiltPlugin;
}

/** 递归列出插件源码树里的 ts / vue 文件（`.vue` 也要查，搬进来的视图最容易残留宿主路径）。 */
function listTsFiles(dir: string): string[] {
  const result: string[] = [];
  for (const entry of readdirSync(dir, {withFileTypes: true})) {
    const full = join(dir, entry.name);
    if (entry.isDirectory()) {
      result.push(...listTsFiles(full));
    } else if (/\.(ts|vue)$/.test(entry.name)) {
      result.push(full);
    }
  }
  return result;
}

interface RecordedSlot {
  readonly name: string;
  readonly key: string;
  readonly select?: (owner: unknown) => unknown;
  readonly component: unknown;
}

function createCtxStub() {
  const slots: RecordedSlot[] = [];
  const commands: Array<{key: string; run: () => void}> = [];
  const opened: Array<Record<string, unknown>> = [];
  const closed: string[] = [];
  const disposers: string[] = [];

  const ctx = {
    pluginId: 'design-prototype',
    workspace: {
      writeDesignDocument: async () => ({path: '', size: 0}),
      watchFile: async () => ({content: '', path: '', dispose: () => {}}),
    },
    designCanvas: {onRequest: () => () => {}, respond: () => {}},
    theme: {getTokensCss: () => ':root{--lx-accent:#000}'},
    previewTabs: {
      open: (spec: Record<string, unknown>) => {
        opened.push(spec);
        return `plugin:design-prototype:${String(spec.id)}`;
      },
      close: (id: string) => closed.push(id),
      closeAll: () => closed.push('*'),
    },
    slots: {
      contribute: (name: string, item: RecordedSlot) => {
        slots.push({...item, name});
        return () => disposers.push(`slot:${item.key}`);
      },
    },
    commands: {
      register: (cmd: {key: string; run: () => void}) => {
        commands.push(cmd);
        return () => disposers.push(`cmd:${cmd.key}`);
      },
    },
  };
  return {ctx, slots, commands, opened, closed, disposers};
}

test('清单 id 必须等于目录名（否则内置根扫描会把插件当坏插件跳过）', () => {
  const manifest = JSON.parse(readFileSync(join(PLUGIN_DIR, 'manifest.json'), 'utf8')) as {
    id: string;
    frontend: {main: string; styles?: string};
  };
  assert.equal(manifest.id, 'design-prototype');
  assert.equal(manifest.frontend.main, 'dist/index.js');
  assert.equal(manifest.frontend.styles, 'dist/index.css', '搬迁后的画布有 CSS 产物，清单必须声明');
});

test('插件源码里不许出现宿主内部依赖：不碰 window.electronAPI，不 import frontend/src', () => {
  const files = listTsFiles(join(PLUGIN_DIR, 'src'));
  assert.ok(files.length >= 6, '插件源码必须包含入口、画布与纯逻辑搬运件');
  for (const file of files) {
    const source = readFileSync(file, 'utf8');
    const label = file.slice(PLUGIN_DIR.length + 1);
    assert.doesNotMatch(source, /window\.electronAPI/, `${label} 直接摸了 window.electronAPI，应走 ctx.workspace / ctx.designCanvas`);
    assert.doesNotMatch(source, /from '\.\.\/\.\.\//, `${label} 引用了插件目录之外的路径，插件产物是单文件 ESM，解析不到`);
    assert.doesNotMatch(source, /from '\.\.\/\.\.\/\.\.\//, `${label} 引用了插件目录之外的路径`);
  }
});

test('纯逻辑搬运件就位：helpers 与 3 个 composable，useDesignDocument 走 ctx.workspace', () => {
  for (const rel of ['canvas/designCanvasHelpers.ts', 'canvas/useDesignComments.ts', 'canvas/useDesignVersions.ts', 'canvas/useDesignDocument.ts']) {
    assert.ok(existsSync(join(PLUGIN_DIR, 'src', rel)), `${rel} 必须已搬进插件（B2）`);
  }
  const doc = readFileSync(join(PLUGIN_DIR, 'src/canvas/useDesignDocument.ts'), 'utf8');
  assert.match(doc, /hostContext\(\)\.workspace/, '保存与监听必须走宿主注入的工作区能力');
  assert.doesNotMatch(doc, /previewFile|writeDesignDocument\?\(/, '不许自己调 IPC：参数形态与回收都归宿主桥');
});

test('视图整块搬进插件：6 个视图在 canvas/ 下，样式一律 CSS Modules（C-3 要求哈希类名）', () => {
  const views = [
    'canvas/DesignCanvasPreview.vue',
    'canvas/DesignCommentLayer.vue',
    'canvas/DesignTweakPanel.vue',
    'canvas/DesignVersionPanel.vue',
    'canvas/DesignOutlinePanel.vue',
    'canvas/DesignVariantsModal.vue',
  ];
  for (const rel of views) {
    const source = readFileSync(join(PLUGIN_DIR, 'src', rel), 'utf8');
    assert.match(source, /<style module>/, `${rel} 的样式必须走 CSS Modules`);
    assert.doesNotMatch(source, /<style scoped>/, `${rel} 不能用 scoped：类名不带哈希会被产物门禁 C-3 判红`);
  }
});

test('内容区只认领自己的插件标签：别的插件标签必须放过（chain 抢错就是白屏）', async () => {
  const plugin = await loadBuiltPlugin();
  const stub = createCtxStub();
  plugin.activate(stub.ctx);

  const slot = stub.slots.find(item => item.name === 'preview.panel.content');
  assert.ok(slot?.select, '必须往 preview.panel.content 贡献渲染器');
  const select = slot.select;
  assert.notEqual(
    select({tab: {kind: 'plugin', pluginId: 'design-prototype', targetId: 'canvas-1'}}),
    null,
    '自己的 plugin 标签要认领',
  );
  assert.equal(select({tab: {kind: 'plugin', pluginId: 'other-plugin', targetId: 'x'}}), null, '别家插件的标签不许抢');
  assert.equal(select({tab: {kind: 'file', targetId: 'a.html'}}), null, '宿主内置标签不许抢');
  assert.equal(select({tab: null}), null);

  // select 必须返回稳定值：每次新建对象会让插件组件重复重挂
  const first = select({tab: {kind: 'plugin', pluginId: 'design-prototype', targetId: 'canvas-1'}});
  const second = select({tab: {kind: 'plugin', pluginId: 'design-prototype', targetId: 'canvas-1'}});
  assert.equal(first, second, 'select 返回值必须是常量对象');
});

test('画布挂常驻层、卡片挂新标签页：两处 list 槽都贡献，画布才不会被切标签卸载', async () => {
  const plugin = await loadBuiltPlugin();
  const stub = createCtxStub();
  plugin.activate(stub.ctx);

  const overlay = stub.slots.find(item => item.name === 'preview.panel.overlay');
  const card = stub.slots.find(item => item.name === 'preview.newTab.cards');
  assert.ok(overlay?.component, '画布必须挂 preview.panel.overlay（跨标签保活）');
  assert.ok(card?.component, '新标签页入口卡片必须由插件贡献，停用即消失');
  assert.equal(overlay.select, undefined, 'list 槽不需要 select');
});

test('不占用斜杠命令：入口只留新标签页卡片，停用后回收标签与全部贡献', async () => {
  const plugin = await loadBuiltPlugin();
  const stub = createCtxStub();
  const dispose = plugin.activate(stub.ctx);

  assert.deepEqual(stub.commands, [], '快捷指令面板不该再出现设计原型入口');

  // 打开口径仍由 designTabs 提供（卡片点击走同一入口），多开必须各占一个 id
  plugin.openCanvas(stub.ctx);
  assert.equal(stub.opened.at(-1)?.title, '设计原型');
  assert.equal(stub.opened.at(-1)?.replaceKey, undefined, '直接打开不该带 replaceKey');
  assert.match(String(stub.opened.at(-1)?.id), /^canvas-\d+$/, '每张画布一个独立 id，否则第二份稿件会覆盖前一份');

  dispose();
  assert.deepEqual(stub.closed, ['*'], '停用必须关掉自己的全部标签');
  assert.deepEqual(stub.disposers.sort(), [
    'slot:design-prototype-canvas',
    'slot:design-prototype-canvas-layer',
    'slot:design-prototype-new-tab-card',
  ]);
});
