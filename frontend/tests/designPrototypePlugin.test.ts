import assert from 'node:assert/strict';
import {copyFileSync, existsSync, mkdtempSync, readFileSync, readdirSync, rmSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {join, resolve} from 'node:path';
import {pathToFileURL} from 'node:url';
import {after, test} from 'node:test';
import * as Vue from 'vue';

/**
 * 设计原型插件（P1）的接线守卫。
 *
 * <p>跑的是**构建产物**而不是 `src/`：插件里带 `.vue`，tsx 解析不了 SFC，只有 dist 才是宿主真正
 * 加载的东西。所以这条用例同时兼任「产物真的能当 ESM 跑起来」的探针。</p>
 */

const PLUGIN_DIR = resolve(process.cwd(), '../plugins/design-prototype');
const tempDirs: string[] = [];

after(() => {
  for (const dir of tempDirs) rmSync(dir, {recursive: true, force: true});
});

/** 产物按 .mjs 复制一份再导入：仓库里没有 `"type": "module"`，直接 import `.js` 会被当 CJS 解析。 */
async function loadBuiltPlugin(): Promise<{activate: (ctx: unknown) => () => void}> {
  (globalThis as unknown as {LingXi: unknown}).LingXi = {vue: Vue};
  const dir = mkdtempSync(join(tmpdir(), 'lx-design-plugin-'));
  tempDirs.push(dir);
  const target = join(dir, 'index.mjs');
  copyFileSync(join(PLUGIN_DIR, 'dist', 'index.js'), target);
  return (await import(pathToFileURL(target).href)) as unknown as {activate: (ctx: unknown) => () => void};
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
  readonly select: (owner: unknown) => unknown;
  readonly component: unknown;
}

function createCtxStub() {
  const slots: RecordedSlot[] = [];
  const commands: Array<{key: string; run: () => void}> = [];
  const opened: Array<Record<string, unknown>> = [];
  const closed: string[] = [];
  const disposers: string[] = [];
  const tabListeners: Array<(payload: {type: string; tabId: string}) => boolean> = [];

  const ctx = {
    pluginId: 'design-prototype',
    workspace: {
      writeDesignDocument: async () => ({path: '', size: 0}),
      watchFile: async () => ({content: '', path: '', dispose: () => {}}),
    },
    designCanvas: {onRequest: () => () => {}, respond: () => {}},
    previewTabs: {
      open: (spec: Record<string, unknown>) => {
        opened.push(spec);
        return `plugin:design-prototype:${String(spec.id)}`;
      },
      close: (id: string) => closed.push(id),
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
    events: {
      on: (_event: string, listener: (payload: {type: string; tabId: string}) => boolean) => {
        tabListeners.push(listener);
        return () => disposers.push('event:new-tab');
      },
    },
  };
  return {ctx, slots, commands, opened, closed, disposers, tabListeners};
}

test('清单 id 必须等于目录名（否则内置根扫描会把插件当坏插件跳过）', () => {
  const manifest = JSON.parse(readFileSync(join(PLUGIN_DIR, 'manifest.json'), 'utf8')) as {
    id: string;
    frontend: {main: string};
  };
  assert.equal(manifest.id, 'design-prototype');
  assert.equal(manifest.frontend.main, 'dist/index.js');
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

test('内容区只认领自己的插件标签：别的插件标签必须放过（chain 抢错就是白屏）', async () => {
  const plugin = await loadBuiltPlugin();
  const stub = createCtxStub();
  plugin.activate(stub.ctx);

  const slot = stub.slots.find(item => item.name === 'preview.panel.content');
  assert.ok(slot, '必须往 preview.panel.content 贡献渲染器');
  assert.notEqual(
    slot.select({tab: {kind: 'plugin', pluginId: 'design-prototype', targetId: 'canvas'}}),
    null,
    '自己的 plugin 标签要认领',
  );
  assert.equal(slot.select({tab: {kind: 'plugin', pluginId: 'other-plugin', targetId: 'x'}}), null, '别家插件的标签不许抢');
  assert.equal(slot.select({tab: {kind: 'file', targetId: 'a.html'}}), null, '宿主内置标签不许抢');
  assert.equal(slot.select({tab: null}), null);

  // select 必须返回稳定值：每次新建对象会让插件组件重复重挂
  const first = slot.select({tab: {kind: 'plugin', pluginId: 'design-prototype', targetId: 'canvas'}});
  const second = slot.select({tab: {kind: 'plugin', pluginId: 'design-prototype', targetId: 'canvas'}});
  assert.equal(first, second, 'select 返回值必须是常量对象');
});

test('新标签页「设计原型」卡片：用 replaceKey 顶掉空白页，其他卡片不接管', async () => {
  const plugin = await loadBuiltPlugin();
  const stub = createCtxStub();
  plugin.activate(stub.ctx);

  const listener = stub.tabListeners[0];
  assert.ok(listener, '必须监听 preview/new-tab');
  assert.equal(listener({type: 'files', tabId: 'new-1'}), false, '文件卡片不该被抢');
  assert.equal(listener({type: 'design', tabId: 'new-7'}), true, '设计卡片必须接管');
  assert.deepEqual(stub.opened.at(-1), {
    id: 'canvas',
    title: '设计原型',
    iconPath: 'M4 4h16v12H4z M8 20h8 M12 16v4',
    data: {fileName: undefined},
    replaceKey: 'new:new-7',
  });
});

test('命令入口能打开画布，停用后回收标签与全部贡献', async () => {
  const plugin = await loadBuiltPlugin();
  const stub = createCtxStub();
  const dispose = plugin.activate(stub.ctx);

  const open = stub.commands.find(cmd => cmd.key === 'design-prototype.open');
  assert.ok(open, '必须注册打开命令（P1 的入口）');
  open.run();
  assert.equal(stub.opened.at(-1)?.id, 'canvas');
  assert.equal(stub.opened.at(-1)?.replaceKey, undefined, '命令入口不该带 replaceKey');

  dispose();
  assert.deepEqual(stub.closed, ['canvas'], '停用必须关掉自己的标签');
  assert.deepEqual(stub.disposers.sort(), ['cmd:design-prototype.open', 'event:new-tab', 'slot:design-prototype-canvas']);
});
