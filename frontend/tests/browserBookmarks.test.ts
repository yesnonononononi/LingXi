import test from 'node:test';
import assert from 'node:assert/strict';
import {createPinia, setActivePinia} from 'pinia';
import {UserConfigAPI} from '../src/services/userConfig';
import {useUserConfigStore} from '../src/stores/userConfigStore';
import {useBrowserBookmarks} from '../src/composables/useBrowserBookmarks';
import type {UserConfigVO} from '../src/types/chat';

/** 收藏列表存在后端 settings.json 的 browser.collectUrls：每次收藏/取消都整表提交。 */
test.beforeEach(() => setActivePinia(createPinia()));

const flush = (): Promise<void> => new Promise(resolve => { setTimeout(resolve, 0); });

function loadConfig(store: ReturnType<typeof useUserConfigStore>, config: Partial<UserConfigVO>): void {
  store.applyConfig(config as UserConfigVO);
  store.loaded = true;
}

test('收藏与取消收藏整表提交到 collectUrls，标题缺失回退主机名', async (t) => {
  const writes: unknown[] = [];
  t.mock.method(UserConfigAPI, 'updateCurrent', async (payload: unknown) => {
    writes.push(payload);
    return {code: 1};
  });
  const store = useUserConfigStore();
  loadConfig(store, {collectUrls: []});
  const api = useBrowserBookmarks();
  assert.deepEqual(api.bookmarks.value, []);

  assert.equal(api.toggleBookmark({url: ' https://www.google.com/ ', title: 'Google'}), true);
  await flush();
  assert.equal(api.isBookmarked('https://www.google.com/'), true);
  assert.deepEqual(writes, [{collectUrls: [{
    url: 'https://www.google.com/',
    title: 'Google',
    createdAt: api.bookmarks.value[0]?.createdAt,
  }]}]);

  api.toggleBookmark({url: 'http://localhost:5173/app'});
  await flush();
  assert.equal(api.bookmarks.value.length, 2);
  assert.equal(api.bookmarks.value[0]?.title, 'localhost:5173');
  assert.equal(api.bookmarks.value[0]?.favicon, undefined, '没有图标就不落 favicon');

  // 页面加载出新标题与图标：补全已收藏的那条
  api.updateBookmarkMeta({url: 'http://localhost:5173/app', title: 'Dev Server', favicon: 'http://localhost:5173/favicon.ico'});
  await flush();
  assert.deepEqual(api.bookmarks.value[0], {
    url: 'http://localhost:5173/app',
    title: 'Dev Server',
    favicon: 'http://localhost:5173/favicon.ico',
    createdAt: api.bookmarks.value[0]?.createdAt,
  });

  assert.equal(api.toggleBookmark({url: 'https://www.google.com/'}), false);
  await flush();
  assert.deepEqual(writes.at(-1), {collectUrls: api.bookmarks.value});
  assert.deepEqual(api.bookmarks.value.map(item => item.url), ['http://localhost:5173/app']);

  api.removeBookmark('http://localhost:5173/app');
  await flush();
  assert.deepEqual(api.bookmarks.value, []);
  assert.deepEqual(writes.at(-1), {collectUrls: []});
});

test('保存失败回滚到写前列表', async (t) => {
  t.mock.method(UserConfigAPI, 'updateCurrent', async () => ({code: 0}));
  t.mock.method(console, 'error', () => {});
  const store = useUserConfigStore();
  loadConfig(store, {collectUrls: [{url: 'https://keep.example.com', title: 'Keep', createdAt: 1}]});
  const api = useBrowserBookmarks();

  api.toggleBookmark({url: 'https://new.example.com', title: 'New'});
  assert.equal(api.bookmarks.value.length, 2, '乐观更新先落地，界面立刻响应');
  await flush();
  assert.deepEqual(api.bookmarks.value, [{url: 'https://keep.example.com', title: 'Keep', createdAt: 1}]);
});

test('旧版本地存储的书签在设置行为空时迁移一次并清掉旧键', async (t) => {
  const legacy = new Map<string, string>([
    ['lingxi-browser-bookmarks', JSON.stringify([{url: 'https://old.example.com', title: 'Old', createdAt: 5}])],
  ]);
  (globalThis as Record<string, unknown>).localStorage = {
    getItem: (key: string) => legacy.get(key) ?? null,
    setItem: (key: string, value: string) => { legacy.set(key, String(value)); },
    removeItem: (key: string) => { legacy.delete(key); },
    clear: () => { legacy.clear(); },
  };
  try {
    t.mock.method(UserConfigAPI, 'current', async () => ({code: 1, data: {collectUrls: []}}));
    const writes: unknown[] = [];
    t.mock.method(UserConfigAPI, 'updateCurrent', async (payload: unknown) => {
      writes.push(payload);
      return {code: 1};
    });
    const store = useUserConfigStore();
    await store.load(true);

    assert.deepEqual(writes, [{collectUrls: [{url: 'https://old.example.com', title: 'Old', createdAt: 5}]}]);
    assert.equal(legacy.has('lingxi-browser-bookmarks'), false, '导入成功后旧键必须清掉');
    assert.equal(store.collectUrls.length, 1);
  } finally {
    delete (globalThis as Record<string, unknown>).localStorage;
  }
});
