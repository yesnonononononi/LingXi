import test from 'node:test';
import assert from 'node:assert/strict';
import {createRequire} from 'node:module';
import fs from 'node:fs';
import path from 'node:path';
import {fileURLToPath} from 'node:url';

/**
 * `useChatDraft` 的两条硬约束：
 * <ol>
 *   <li><b>不存在任何周期保存</b>：没有定时器，输入不会自己写库（保存只发生在四个明确时机）；</li>
 *   <li><b>切会话时写回的是旧会话</b>：A 的字绝不能存进 B。</li>
 * </ol>
 *
 * <p>为什么用源码静态断言而不是「跑一段时间看有没有请求」：定时器可以在几秒之后才第一次触发，
 * 靠等待证明「没有定时器」永远证明不了。静态断言直接钉住实现事实，行为用例再补上
 * 「输入之后确实没有写库」这一侧。</p>
 */

const requireCjs = createRequire(import.meta.url);

interface ModuleStub {
  test: RegExp;
  exports: Record<string, unknown>;
}

interface MemoryNode {
  tag: string;
  children: MemoryNode[];
}

interface Harness {
  loadFromSrc: (relative: string, options?: {moduleStubs?: ModuleStub[]}) => Record<string, unknown>;
  mountComponent: (t: unknown, component: unknown, props: Record<string, unknown>) => MemoryNode;
}

const harness = requireCjs('./support/chatProcessHarness.cjs') as Harness;
const vue = requireCjs('vue') as {ref: <T>(value: T) => {value: T}; nextTick: () => Promise<void>};

const HERE = path.dirname(fileURLToPath(import.meta.url));
const SOURCE = fs.readFileSync(path.resolve(HERE, '../src/composables/useChatDraft.ts'), 'utf8');

/** 草稿载荷（与 services/draft 的 SessionDraftPayload 同形）。 */
interface DraftPayload {
  text: string;
  images: Array<{id: string; name: string}>;
}

interface SavedCall {
  sessionId: string;
  payload: DraftPayload;
}

interface DraftBridgeState {
  sessionId: {value: string | null};
  text: {value: string};
  images: {value: Array<{id: string; name: string}>};
}

interface ChatDraftApi {
  saving: {value: boolean};
  saveNow: () => Promise<void>;
  uploadImage: (file: unknown) => Promise<{id: string; name: string} | null>;
  clearAfterSend: () => void;
  imageUrl: (sessionId: string, imageId: string) => string;
  adoptSession: (sessionId: string) => void;
}

/** 装配被测模块：草稿接口换成可观测的桩，请求不外发。 */
function loadUseChatDraft(serverDrafts: Map<string, DraftPayload>, saved: SavedCall[], fetched: string[]) {
  const drafts = {
    fetchDraft: async (sessionId: string) => {
      fetched.push(sessionId);
      return {code: 1, data: serverDrafts.get(sessionId) ?? {text: '', images: []}};
    },
    saveDraft: async (sessionId: string, payload: DraftPayload) => {
      saved.push({sessionId, payload});
      serverDrafts.set(sessionId, payload);
      return {code: 1};
    },
    flushDraft: () => {},
    uploadDraftImage: async () => ({code: 1, data: {id: 'up-1', name: 'photo.png'}}),
    draftImageUrl: (sessionId: string, imageId: string) => `/session/${sessionId}/draft/images/${imageId}`,
  };
  const module = harness.loadFromSrc('composables/useChatDraft.ts', {
    moduleStubs: [{test: /services[\\/]draft$/, exports: drafts}],
  });
  return module.useChatDraft as (bridge: unknown) => ChatDraftApi;
}

/**
 * 装一个最小 `window` 替身。
 *
 * <p>`useChatDraft` 在 setup 里注册 `beforeunload`、在卸载时取消它，而 node 测试环境没有 window。
 * 替身**全程保留**（每个测试文件各自一个进程），否则 Vue 卸载组件时的钩子会踩到 undefined。</p>
 */
function installWindow(): void {
  const holder = globalThis as unknown as {window?: unknown};
  holder.window = {
    addEventListener: () => {},
    removeEventListener: () => {},
    setTimeout,
    clearTimeout,
    setInterval,
    clearInterval,
  };
}

/** 输入区替身：正文与附件列表的唯一真源。 */
function createBridge(state: DraftBridgeState) {
  const applied: Array<{sessionId: string; images: Array<{id: string; name: string}>}> = [];
  const bridge = {
    sessionId: () => state.sessionId.value,
    readText: () => state.text.value,
    writeText: (text: string) => {
      state.text.value = text;
    },
    readImages: () => state.images.value,
    applyImages: (sessionId: string, images: Array<{id: string; name: string}>) => {
      state.images.value = images;
      applied.push({sessionId, images});
    },
  };
  return {bridge, applied};
}

/**
 * 补齐 window 上的监听接口。
 *
 * <p>harness 的挂载器会把 `window` 换成只带定时器的极简替身，而 `useChatDraft` 在 setup 里
 * 注册 `beforeunload`（关窗前最后一次写）—— 这里补上两个空实现，让被测模块按真实形状运行。</p>
 */
function ensureWindowApi(): void {
  const holder = globalThis as unknown as {
    window?: {addEventListener?: unknown; removeEventListener?: unknown};
  };
  const current = holder.window;
  if (current && typeof current.addEventListener !== 'function') {
    current.addEventListener = () => {};
    current.removeEventListener = () => {};
  }
}

/** 让 watch 的「保存 → 载入」两段异步流程跑完。 */
async function settle(): Promise<void> {
  for (let round = 0; round < 3; round += 1) {
    await new Promise(resolve => setTimeout(resolve, 0));
    await vue.nextTick();
  }
}

test('useChatDraft：源码里没有任何定时器（用户明确否决过周期保存）', () => {
  assert.equal(/\bsetInterval\s*\(/.test(SOURCE), false,
    'useChatDraft 不得使用 setInterval 周期保存草稿');
  assert.equal(/\bsetTimeout\s*\(/.test(SOURCE), false,
    'useChatDraft 不得使用 setTimeout（防抖保存与周期保存同性质）');
  // 保存时机必须仍然是那四个明确的时机：切会话 / 失焦(saveNow) / 关窗 / 发送后清空。
  assert.ok(SOURCE.includes('saveNow'), '必须保留显式保存入口 saveNow');
  assert.ok(SOURCE.includes('beforeunload'), '必须保留关窗前最后一次写');
  assert.ok(SOURCE.includes('clearAfterSend'), '必须保留发送后清空');
});

test('useChatDraft：输入之后不会自己写库，只有显式保存才落盘', async t => {
  installWindow();
  const serverDrafts = new Map<string, DraftPayload>();
  const saved: SavedCall[] = [];
  const fetched: string[] = [];
  const useChatDraft = loadUseChatDraft(serverDrafts, saved, fetched);

  const state: DraftBridgeState = {sessionId: vue.ref<string | null>('A'), text: vue.ref(''), images: vue.ref([])};
  const {bridge} = createBridge(state);
  let api: ChatDraftApi | undefined;
  harness.mountComponent(t, {
    setup() {
      ensureWindowApi();
      api = useChatDraft(bridge);
      return () => null;
    },
  }, {});
  const draft = api as ChatDraftApi;
  await settle();
  assert.deepEqual(fetched, ['A'], '进入会话要读一次草稿');

  state.text.value = '正在打的字';
  await settle();
  assert.deepEqual(saved, [], '输入本身绝不能触发写库（没有周期保存）');

  await draft.saveNow();
  assert.equal(saved.length, 1, '显式保存必须落盘一次');
  assert.equal(saved[0].sessionId, 'A');
  assert.equal(saved[0].payload.text, '正在打的字');
});

test('useChatDraft：切会话时写回的是旧会话，新会话内容随后覆盖输入区', async t => {
  installWindow();
  const serverDrafts = new Map<string, DraftPayload>([
    ['A', {text: 'A 的旧草稿', images: []}],
    ['B', {text: 'B 的草稿', images: []}],
  ]);
  const saved: SavedCall[] = [];
  const fetched: string[] = [];
  const useChatDraft = loadUseChatDraft(serverDrafts, saved, fetched);

  const state: DraftBridgeState = {sessionId: vue.ref<string | null>('A'), text: vue.ref(''), images: vue.ref([])};
  const {bridge} = createBridge(state);
  let api: ChatDraftApi | undefined;
  harness.mountComponent(t, {
    setup() {
      ensureWindowApi();
      api = useChatDraft(bridge);
      return () => null;
    },
  }, {});
  const draft = api as ChatDraftApi;
  await settle();
  assert.equal(state.text.value, 'A 的旧草稿', '进入 A 必须载入它的草稿');

  state.text.value = 'A 改过的字';
  state.sessionId.value = 'B';
  await settle();

  assert.equal(saved.length, 1, '切走的会话必须被写回一次');
  assert.equal(saved[0].sessionId, 'A', '写回的必须是**旧**会话 A（不是切过去的 B）');
  assert.equal(saved[0].payload.text, 'A 改过的字', '写回的是切走那一刻输入区里的内容');
  assert.equal(state.text.value, 'B 的草稿', '切到 B 之后输入区是 B 的草稿');
  assert.deepEqual(fetched, ['A', 'B'], '两个会话各读一次草稿');
  void draft;
});

test('useChatDraft：失焦保存在途时立即发送清空，串行写链保证服务端最终为清空态且保留图片', async t => {
  installWindow();
  const serverDrafts = new Map<string, DraftPayload>([
    ['A', {text: '', images: [{id: 'img-1', name: 'keep.png'}]}],
  ]);
  const saved: SavedCall[] = [];
  let releaseFirstSave: (() => void) | null = null;
  let saveCalls = 0;

  const drafts = {
    fetchDraft: async (sessionId: string) => ({
      code: 1,
      data: serverDrafts.get(sessionId) ?? {text: '', images: []},
    }),
    saveDraft: async (sessionId: string, payload: DraftPayload) => {
      saveCalls += 1;
      if (saveCalls === 1) {
        await new Promise<void>(resolve => {
          releaseFirstSave = resolve;
        });
      }
      saved.push({sessionId, payload});
      serverDrafts.set(sessionId, payload);
      return {code: 1};
    },
    flushDraft: () => {},
    uploadDraftImage: async () => ({code: 1, data: {id: 'up-1', name: 'photo.png'}}),
    draftImageUrl: (sessionId: string, imageId: string) => `/session/${sessionId}/draft/images/${imageId}`,
  };
  const module = harness.loadFromSrc('composables/useChatDraft.ts', {
    moduleStubs: [{test: /services[\\/]draft$/, exports: drafts}],
  });
  const useChatDraft = module.useChatDraft as (bridge: unknown) => ChatDraftApi;

  const state: DraftBridgeState = {
    sessionId: vue.ref<string | null>('A'),
    text: vue.ref(''),
    images: vue.ref([]),
  };
  const {bridge} = createBridge(state);
  let api: ChatDraftApi | undefined;
  harness.mountComponent(t, {
    setup() {
      ensureWindowApi();
      api = useChatDraft(bridge);
      return () => null;
    },
  }, {});
  const draft = api as ChatDraftApi;
  await settle();

  // 1. 用户输入补充正文并触发失焦保存（请求 1 卡在途）
  state.text.value = '补充要求';
  const blurSave = draft.saveNow();
  await settle();
  assert.equal(saveCalls, 1, '失焦保存应已发出请求 1');

  // 2. 补充发送受理成功：仅清空正文、保留图片，再同步草稿（请求 2 必须排队在请求 1 之后，不得被误判无变化）
  state.text.value = '';
  const clearSave = draft.saveNow();
  await settle();
  assert.equal(saveCalls, 1, '请求 1 未完成前，请求 2 必须串行等待而不是并发发出');

  // 3. 放行请求 1，串行链随后执行请求 2，服务端最终状态必须为空正文 + 保留图片
  releaseFirstSave!();
  await Promise.all([blurSave, clearSave]);
  assert.equal(saveCalls, 2);
  assert.deepEqual(
    saved.map(item => item.payload.text),
    ['补充要求', ''],
    '写回顺序必须严格先旧后新，旧的失焦保存不得覆盖清空结果',
  );
  assert.deepEqual(serverDrafts.get('A'), {
    text: '',
    images: [{id: 'img-1', name: 'keep.png'}],
  });
});
