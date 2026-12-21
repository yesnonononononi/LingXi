import test from 'node:test';
import assert from 'node:assert/strict';
import {createRenderer, defineComponent, nextTick} from 'vue';
import type {StorageUsageReport} from '../src/services/storageUsage';
import {StorageUsageAPI} from '../src/services/storageUsage';
import type {Result} from '../src/services/types';
import http from '../src/services/interceptor';
import {useStorageUsage} from '../src/views/settings/tabs/useStorageUsage';
import {setPreference} from '../src/i18n';
import {useToast} from '../src/composables/useToast';

function takeToast(): string | undefined {
  const {toasts, dismiss} = useToast();
  const message = toasts.value[toasts.value.length - 1]?.message;
  for (const item of [...toasts.value]) dismiss(item.id);
  return message;
}

test.beforeEach(() => takeToast());

/** 假节点与渲染器沿用 executionCleanup.test.ts：只说「挂了什么、传了什么 prop」，不接真实 DOM。 */
interface Element {
  tag: string;
  text: string;
  props: Record<string, any>;
  children: Element[];
  parent: Element | null;
  style: Record<string, string>;
  addEventListener: (type: string, handler: unknown) => void;
  removeEventListener: (type: string, handler: unknown) => void;
}

const element = (tag: string, text = ''): Element => ({
  tag, text, props: {}, children: [], parent: null, style: {},
  addEventListener: () => {}, removeEventListener: () => {},
});

function renderer() {
  return createRenderer<Element, Element>({
    createElement: tag => element(tag), createText: value => element('#text', value),
    createComment: value => element('#comment', value),
    setText: (node, value) => { node.text = value; },
    setElementText: (node, value) => { node.text = value; node.children = []; },
    parentNode: node => node.parent,
    nextSibling: node => node.parent?.children[node.parent.children.indexOf(node) + 1] ?? null,
    patchProp: (node, key, _previous, value) => { node.props[key] = value; },
    insert: (node, parent, anchor = null) => {
      node.parent = parent;
      const index = anchor ? parent.children.indexOf(anchor) : -1;
      if (index < 0) parent.children.push(node); else parent.children.splice(index, 0, node);
    },
    remove: node => {
      if (node.parent) node.parent.children.splice(node.parent.children.indexOf(node), 1);
      node.parent = null;
    },
  });
}

async function settle() { await new Promise(resolve => setImmediate(resolve)); await nextTick(); }

function mount() {
  let state!: ReturnType<typeof useStorageUsage>;
  const app = renderer().createApp(defineComponent({ setup() { state = useStorageUsage(); return () => null; } }));
  app.mount(element('root'));
  return { state, app };
}

const REPORT: StorageUsageReport = {
  entries: [
    {key: 'CHECKPOINTS', bytes: 300 * 1024, fileCount: 3},
    {key: 'DATABASE', bytes: 100 * 1024, fileCount: 1},
  ],
  totalBytes: 400 * 1024,
  partial: true,
};

function mockUsage(t: { mock: any }, value: Result<StorageUsageReport>) {
  return t.mock.method(StorageUsageAPI, 'usage', async () => value);
}

test('占用统计走只读 GET /storage/usage', async t => {
  const read = t.mock.method(http, 'get', async () => ({code: 1, data: REPORT}));
  await StorageUsageAPI.usage();
  assert.deepEqual(read.mock.calls[0]?.arguments, ['/storage/usage']);
});

test('按类别渲染占比与宽度，合计与截断标志照接口返回', async t => {
  setPreference('zh-CN');
  mockUsage(t, {code: 1, data: REPORT});
  const { state, app } = mount();
  t.after(() => app.unmount());
  await state.load();

  assert.equal(state.report.value?.partial, true);
  assert.equal(state.totalText.value, '400 KB');
  assert.deepEqual(state.rows.value, [
    {key: 'CHECKPOINTS', label: '执行检查点', size: '300 KB', percent: '75.0%', width: 75},
    {key: 'DATABASE', label: '数据库', size: '100 KB', percent: '25.0%', width: 25},
  ]);
});

test('接口返回不完整时按契约错误提示，不留半截数字在界面上', async t => {
  setPreference('zh-CN');
  mockUsage(t, {code: 1, data: {entries: [{key: 'CHECKPOINTS', bytes: 1}], totalBytes: 1} as any});
  const { state, app } = mount();
  t.after(() => app.unmount());
  await state.load();

  assert.equal(state.report.value, null, '缺字段的响应不能当数据渲染');
  assert.equal(takeToast(), '占用统计接口返回不完整');
});
