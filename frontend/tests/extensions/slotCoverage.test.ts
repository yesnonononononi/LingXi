import assert from 'node:assert/strict';
import {readdirSync, readFileSync} from 'node:fs';
import {join, resolve} from 'node:path';
import {beforeEach, test} from 'node:test';
import {type Component, createRenderer, defineComponent, h, nextTick} from 'vue';
import {loadComponent} from '../helpers/sfcModule';
import {checkCoverage} from '../../scripts/check-slot-coverage.mjs';
import {
    CHAT_DOMAIN_SLOT_NAMES,
    globalSlotRegistry,
    LEGACY_SLOT_MAPPINGS,
    SETTINGS_AND_MODEL_SLOT_NAMES,
    STATS_AND_SHELL_SLOT_NAMES,
    STRUCTURE_SLOT_NAMES,
} from '../../src/extensions';

interface TestNode {
  tag: string;
  text?: string;
  children: TestNode[];
}

function createMemoryRenderer() {
  const root: TestNode = {tag: 'root', children: []};
  const {render} = createRenderer<TestNode, TestNode>({
    createElement: tag => ({tag, children: []}),
    createText: text => ({tag: '#text', text, children: []}),
    createComment: text => ({tag: '#comment', text, children: []}),
    setElementText(el, text) {
      el.children = text ? [{tag: '#text', text, children: []}] : [];
    },
    setText(node, text) {
      node.text = text;
    },
    insert(child, parent, anchor) {
      const prevParent = (child as unknown as {parent?: TestNode}).parent;
      if (prevParent) {
        const oldIdx = prevParent.children.indexOf(child);
        if (oldIdx >= 0) prevParent.children.splice(oldIdx, 1);
      }
      (child as unknown as {parent?: TestNode}).parent = parent;
      if (anchor) {
        const idx = parent.children.indexOf(anchor);
        if (idx >= 0) {
          parent.children.splice(idx, 0, child);
          return;
        }
      }
      parent.children.push(child);
    },
    remove(child) {
      const parent = (child as unknown as {parent?: TestNode}).parent;
      if (!parent) return;
      const idx = parent.children.indexOf(child);
      if (idx >= 0) parent.children.splice(idx, 1);
    },
    parentNode: node => (node as unknown as {parent?: TestNode}).parent ?? null,
    nextSibling(node) {
      const parent = (node as unknown as {parent?: TestNode}).parent;
      if (!parent) return null;
      const idx = parent.children.indexOf(node);
      return idx >= 0 && idx + 1 < parent.children.length ? parent.children[idx + 1] : null;
    },
    patchProp() {},
  });

  function collectText(node: TestNode = root): string {
    if (node.tag === '#text') return node.text ?? '';
    if (node.tag === '#comment') return '';
    return node.children.map(collectText).join('');
  }

  return {root, render, collectText};
}

function walk(dir: string, exts: string[], out: string[] = []): string[] {
  for (const d of readdirSync(dir, {withFileTypes: true})) {
    if (d.name === 'node_modules' || d.name.startsWith('.')) continue;
    const full = join(dir, d.name);
    if (d.isDirectory()) walk(full, exts, out);
    else if (exts.some(ext => d.name.endsWith(ext))) out.push(full);
  }
  return out;
}

beforeEach(() => {
  globalSlotRegistry.reset();
});

test('双向覆盖门禁：SlotMap 声明与全仓 <SlotOutlet> 挂载点严格对齐', () => {
  const pointsDir = resolve(process.cwd(), 'src/extensions/points');
  const srcRoot = resolve(process.cwd(), 'src');
  const pointsFiles = walk(pointsDir, ['.ts']).map(f => ({content: readFileSync(f, 'utf8')}));
  const sourceFiles = walk(srcRoot, ['.vue', '.ts']).map(f => ({content: readFileSync(f, 'utf8')}));
  // 第三维（运行时注册清单）必须一起传：漏传时 unregisteredSlots 恒为空，门禁等于少一条腿。
  const bundleContent = readFileSync(resolve(srcRoot, 'extensions/bundle.ts'), 'utf8');
  const res = checkCoverage(pointsFiles, sourceFiles, bundleContent);

  assert.deepEqual(res.danglingOutlets, [], '发现未声明的 SlotOutlet');
  assert.deepEqual(res.unmountedSlots, [], '发现已声明但未挂载的 SlotMap 槽位');
  assert.deepEqual(res.unregisteredSlots, [], '发现 SlotMap 已声明但漏入运行时注册清单的槽位');
  assert.ok(res.declaredCount >= 59);
});

test('参数化崩溃退位：所有 single 存量与结构点在插件抛错时均自动退位回落内置', async (t) => {
  const SlotOutlet = (await loadComponent('extensions/slots/SlotOutlet.vue', t)) as Component;
  const {root, render, collectText} = createMemoryRenderer();

  const singleSlotNames = [
    ...LEGACY_SLOT_MAPPINGS.map(m => m.slot),
    ...STRUCTURE_SLOT_NAMES.filter(
      // 这三个是 hoc/list 语义，塞进 single 参数化等于测一个不存在的配置（hoc 崩溃隔离在内核用例里）。
      name => name !== 'conversation.message.bubble'
        && name !== 'conversation.input.ornament'
        && name !== 'settings.general.item'
        && name !== 'shell.overlay',
    ),
    ...CHAT_DOMAIN_SLOT_NAMES,
    ...SETTINGS_AND_MODEL_SLOT_NAMES,
    ...STATS_AND_SHELL_SLOT_NAMES,
  ];

  const Crashing = defineComponent({
    setup() {
      throw new Error('slot crash');
    },
  });

  for (const slotName of singleSlotNames) {
    globalSlotRegistry.declareSlot(slotName as never, {kind: 'single'} as never);
    render(
      h(SlotOutlet, {name: slotName, kind: 'single'}, {default: () => `OK:${slotName}`}),
      root,
    );
    globalSlotRegistry.contribute(slotName as never, {key: 'boom', component: Crashing} as never, 'bad');
    await nextTick();
    await nextTick();
    assert.equal(collectText(), `OK:${slotName}`, `${slotName} 崩溃后必须回落内置`);
  }

  assert.equal(globalSlotRegistry.listErrors().length, singleSlotNames.length);
  render(null, root);
});
