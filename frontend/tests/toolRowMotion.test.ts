import test from 'node:test';
import assert from 'node:assert/strict';
import {
  DEFAULT_TOOL_ROW_MOTION,
  TOOL_ROW_MOTION_OPTIONS,
  TOOL_ROW_MOTION_STORAGE_KEY,
  initToolRowMotion,
  normalizeToolRowMotion,
  readToolRowMotion,
  useToolRowMotion,
  writeToolRowMotion,
} from '../src/composables/useToolRowMotion';

function withFakeBrowserEnv(t: test.TestContext) {
  const store = new Map<string, string>();
  const dataset: Record<string, string> = {};
  const savedStorage = Object.getOwnPropertyDescriptor(globalThis, 'localStorage');
  const savedDocument = Object.getOwnPropertyDescriptor(globalThis, 'document');

  Object.defineProperty(globalThis, 'localStorage', {
    configurable: true,
    value: {
      getItem: (key: string) => store.get(key) ?? null,
      setItem: (key: string, value: string) => { store.set(key, value); },
      removeItem: (key: string) => { store.delete(key); },
    },
  });
  Object.defineProperty(globalThis, 'document', {
    configurable: true,
    value: { documentElement: { dataset } },
  });

  t.after(() => {
    if (savedStorage) Object.defineProperty(globalThis, 'localStorage', savedStorage);
    else delete (globalThis as Record<string, unknown>).localStorage;
    if (savedDocument) Object.defineProperty(globalThis, 'document', savedDocument);
    else delete (globalThis as Record<string, unknown>).document;
  });

  return { store, dataset };
}

test('工具行入场动效选项包含四种模式且默认值为 expand', () => {
  assert.equal(DEFAULT_TOOL_ROW_MOTION, 'expand');
  assert.deepEqual(
    TOOL_ROW_MOTION_OPTIONS.map(option => option.value),
    ['expand', 'blur', 'slide', 'none'],
  );
  assert.equal(normalizeToolRowMotion('blur'), 'blur');
  assert.equal(normalizeToolRowMotion('slide'), 'slide');
  assert.equal(normalizeToolRowMotion('none'), 'none');
  assert.equal(normalizeToolRowMotion('unknown'), 'expand');
  assert.equal(normalizeToolRowMotion(null), 'expand');
});

test('writeToolRowMotion 与 initToolRowMotion 持久化到 localStorage 并同步根元素 data 属性', t => {
  const { store, dataset } = withFakeBrowserEnv(t);

  assert.equal(readToolRowMotion(), 'expand');
  assert.equal(initToolRowMotion(), 'expand');
  assert.equal(dataset.toolRowMotion, 'expand');

  const { motion, setMotion } = useToolRowMotion();
  assert.equal(motion.value, 'expand');

  setMotion('blur');
  assert.equal(motion.value, 'blur');
  assert.equal(store.get(TOOL_ROW_MOTION_STORAGE_KEY), 'blur');
  assert.equal(dataset.toolRowMotion, 'blur');

  writeToolRowMotion('none');
  assert.equal(motion.value, 'none');
  assert.equal(store.get(TOOL_ROW_MOTION_STORAGE_KEY), 'none');
  assert.equal(dataset.toolRowMotion, 'none');

  // 非法缓存值启动时自动回退到默认 expand
  store.set(TOOL_ROW_MOTION_STORAGE_KEY, 'invalid-mode');
  assert.equal(initToolRowMotion(), 'expand');
  assert.equal(dataset.toolRowMotion, 'expand');
});
