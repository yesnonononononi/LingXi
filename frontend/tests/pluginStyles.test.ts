import assert from 'node:assert/strict';
import {afterEach, beforeEach, test} from 'node:test';
import {
    registerPlugin,
    resetPluginHost,
    togglePlugin,
    unregisterPlugin,
    usePluginHost
} from '../src/plugins/pluginHost';
import {addPluginStyle, countPluginStyles} from '../src/plugins/pluginStyles';
import type {Disposable} from '../src/plugins/types';

interface FakeStyleEl {
  attrs: Record<string, string>;
  textContent: string;
  setAttribute: (k: string, v: string) => void;
  getAttribute: (k: string) => string | null;
  remove: () => void;
}

let styleNodes: FakeStyleEl[] = [];

/** 只实现插件样式注入用到的那点 DOM：createElement + head.appendChild + node.remove。 */
function installFakeDocument(): () => void {
  const globals = globalThis as Record<string, unknown>;
  const prevDocument = globals.document;
  styleNodes = [];
  globals.document = {
    head: {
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
  return () => {
    if (prevDocument === undefined) delete globals.document;
    else globals.document = prevDocument;
    styleNodes = [];
  };
}

let restoreDocument: (() => void) | null = null;

beforeEach(() => {
  resetPluginHost();
  restoreDocument = installFakeDocument();
});

afterEach(() => {
  resetPluginHost();
  restoreDocument?.();
  restoreDocument = null;
});

/** G-2：同 key 幂等、按插件归属清理。 */
test('G-2 插件样式同 key 重复注入只剩一个节点，停用/卸载按 pluginId 全清', async () => {
  const disposes: Disposable[] = [];
  await registerPlugin({
    id: 'test.styles',
    name: 'Styles',
    version: '1.0.0',
    activate(ctx) {
      disposes.push(ctx.styles.add('[data-slot="chat.input"] { color: red }', {key: 'bundle'}));
      disposes.push(ctx.styles.add('.later { color: blue }', {key: 'bundle'}));
      ctx.styles.add('[data-slot="chat.input"] .x { color: lime }', {key: 'extra'});
    },
  }, {autoActivate: true});

  const host = usePluginHost();
  assert.equal(host.plugins.value[0]?.active, true, host.plugins.value[0]?.error);
  assert.equal(styleNodes.length, 2, '同 key 的两份只剩最后一份，另一个 key 独立成节点');
  const bundle = styleNodes.find(node => node.getAttribute('data-lx-key') === 'bundle');
  assert.equal(bundle?.getAttribute('data-lx-plugin'), 'test.styles');
  assert.match(bundle?.textContent ?? '', /\.later\b/, '保留的是最后一次注入的内容');
  assert.equal(host.plugins.value[0]?.styleCount, 2, 'styleCount 报存活节点数而非调用次数');

  disposes[0]?.();
  assert.equal(countPluginStyles('test.styles'), 2, '被顶掉的旧句柄再 dispose 不得误删新节点');
  assert.equal(styleNodes.length, 2);
  assert.match(styleNodes.find(n => n.getAttribute('data-lx-key') === 'bundle')?.textContent ?? '', /\.later\b/);

  // 停用：走了 ctx.styles.add 的节点由 disposables 回收
  await togglePlugin('test.styles');
  assert.equal(styleNodes.length, 0, '停用后不留孤儿 style 节点');
  assert.equal(host.plugins.value[0]?.styleCount, 0);
});

/** G-2 兜底：插件绕过 track 自己 add 又没 dispose，卸载也必须清干净。 */
test('G-2 卸载按 pluginId 强制清扫未登记的样式节点', () => {
  addPluginStyle('test.force', '[data-slot="sidebar"] { color: red }', {key: 'a'});
  addPluginStyle('test.force', '[data-slot="sidebar"] .b { color: blue }', {key: 'b'});
  addPluginStyle('test.other', '[data-slot="sidebar"] { color: lime }');
  assert.equal(styleNodes.length, 3);

  unregisterPlugin('test.force');
  assert.equal(countPluginStyles('test.force'), 0);
  assert.equal(styleNodes.length, 1, '别的插件的节点不受牵连');
  assert.equal(styleNodes[0]?.getAttribute('data-lx-plugin'), 'test.other');
});

/** G-3：严格模式只放行带锚点的规则。 */
test('G-3 严格模式：无 [data-lx-region]/[data-slot] 锚点的规则直接抛错且不落节点', () => {
  assert.throws(
    () => addPluginStyle('test.scoped', '.bare { color: red }', {scoped: true}),
    /缺少 \[data-lx-region\] 或 \[data-slot\] 锚点/,
  );
  assert.equal(styleNodes.length, 0, '校验失败不得留下半份样式');

  // 逗号列表里只要有一条裸选择器就要拦
  assert.throws(
    () => addPluginStyle('test.scoped', '[data-slot="chat.input"], .sneaky { color: red }', {scoped: true}),
    /\.sneaky/,
  );

  // @media 里的规则同样受约束
  assert.throws(
    () => addPluginStyle('test.scoped', '@media (min-width: 600px) { .wide { color: red } }', {scoped: true}),
    /\.wide/,
  );

  // 带锚点（含 @keyframes 与 @media 包裹）通过
  addPluginStyle(
    'test.scoped',
    [
      '@keyframes lx-fade { from { opacity: 0 } to { opacity: 1 } }',
      '[data-slot="chat.input"] .ok { animation: lx-fade 120ms }',
      '@media (min-width: 600px) { [data-lx-region="sidebar"] .ok { gap: 4px } }',
    ].join('\n'),
    {scoped: true},
  );
  assert.equal(styleNodes.length, 1);
  assert.match(styleNodes[0]?.textContent ?? '', /lx-fade/);
});

/** 未开严格模式时只做归属与幂等，不管选择器（走构建链的插件由 CSS Modules 保证隔离）。 */
test('非严格模式允许任意选择器，隔离交给构建期 CSS Modules', () => {
  addPluginStyle('test.loose', '.anything { color: red }', {key: 'bundle'});
  assert.equal(styleNodes.length, 1);
  assert.equal(styleNodes[0]?.getAttribute('data-lx-plugin'), 'test.loose');
});
