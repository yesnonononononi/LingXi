import test from 'node:test';
import assert from 'node:assert/strict';
import {computed, nextTick, ref, type Ref} from 'vue';
import {chatApi, type FetchResult} from '../src/services/chat';
import {useSidebarSessionSearch} from '../src/composables/sidebar/useSidebarSessionSearch';
import {useSessionUserHistory} from '../src/composables/chat/useSessionUserHistory';
import {useSessionSearchNav} from '../src/views/chat/useSessionSearchNav';
import type {ChatMessage, ChatSession, SessionSearchHit, SessionUserMessagePageVO} from '../src/types/chat';

/**
 * 侧栏会话搜索（标题 > 纯用户消息并集）与会话内命中定位导航的回归测试。
 *
 * <p>覆盖两条最容易被改坏的边界：① 防抖 + AbortController + 序号三重护栏下，晚到的旧响应
 * 绝不能覆盖新查询结果；② 命中 ID 的时间序（后端最新在前 → 前端升序）、默认落最新一处、
 * 仅 1 处时上下切换无动作、跨历史分页按游标补拉命中即停、切走会话清除导航态。</p>
 */

const session = (id: string, extra: Partial<ChatSession> = {}): ChatSession => ({
  id,
  title: id,
  createdAt: 0,
  lastActivityAt: 0,
  modelId: '',
  activeTools: [],
  messages: [],
  ...extra,
});

const hit = (sessionId: string, matchedMessageIds: string[]): SessionSearchHit => ({
  session: session(sessionId),
  matchType: matchedMessageIds.length > 0 ? 'MESSAGE' : 'TITLE',
  matchedMessageIds,
});

const deferred = <T>() => {
  let resolve!: (value: T) => void;
  const promise = new Promise<T>(res => {
    resolve = res;
  });
  return {promise, resolve};
};

/** 冲掉当前微任务队列与 Vue 调度队列：一次 await 只推进一层，链路里有多层 await。 */
const flushAsync = async (): Promise<void> => {
  for (let round = 0; round < 3; round++) {
    await Promise.resolve();
    await nextTick();
  }
};

interface SearchCall {
  keyword: string;
  signal?: AbortSignal;
  resolve: (value: FetchResult<SessionSearchHit[]>) => void;
}

function stubSearch(t: test.TestContext): SearchCall[] {
  const calls: SearchCall[] = [];
  t.mock.method(
    chatApi,
    'searchSessions',
    (keyword: string, _limit?: number, signal?: AbortSignal) =>
      new Promise<FetchResult<SessionSearchHit[]>>(resolve => {
        calls.push({keyword, signal, resolve});
      }),
  );
  return calls;
}

test('SS-1 连续击键合并为一次请求，晚到的旧响应不得覆盖新结果', async t => {
  t.mock.timers.enable({apis: ['setTimeout']});
  const calls = stubSearch(t);
  const search = useSidebarSessionSearch();

  search.query.value = '登';
  await nextTick();
  t.mock.timers.tick(100);
  search.query.value = '登录';
  await nextTick();
  t.mock.timers.tick(100);
  assert.equal(calls.length, 0, '防抖窗口内不得发出请求');

  t.mock.timers.tick(150);
  assert.equal(calls.length, 1);
  assert.equal(calls[0]!.keyword, '登录');

  search.query.value = '登录超时';
  await nextTick();
  t.mock.timers.tick(250);
  assert.equal(calls.length, 2);
  assert.equal(calls[0]!.signal?.aborted, true, '新查询必须取消在途的旧请求');

  // 新查询先返回，旧查询后返回：结果只认最后一次查询。
  calls[1]!.resolve({ok: true, data: [hit('s-new', ['9001'])]});
  await flushAsync();
  calls[0]!.resolve({ok: true, data: [hit('s-old', ['9002'])]});
  await flushAsync();

  assert.deepEqual(search.results.value.map(item => item.session.id), ['s-new']);
  assert.equal(search.loading.value, false);
  assert.equal(search.error.value, '');
});

test('SS-2 清空查询取消在途请求、清空结果并通知宿主收起定位条', async t => {
  t.mock.timers.enable({apis: ['setTimeout']});
  const calls = stubSearch(t);
  let cleared = 0;
  const search = useSidebarSessionSearch({onClear: () => { cleared += 1; }});

  search.query.value = '登录';
  await nextTick();
  t.mock.timers.tick(250);
  assert.equal(calls.length, 1);

  search.query.value = '';
  await nextTick();
  assert.equal(calls[0]!.signal?.aborted, true, '清空查询必须取消在途请求');
  assert.equal(cleared, 1, '清空查询必须通知宿主收起消息定位条');
  assert.deepEqual(search.results.value, []);
  assert.equal(search.loading.value, false);

  // 迟到的响应不能再把结果写回来。
  calls[0]!.resolve({ok: true, data: [hit('s-1', ['9001'])]});
  await flushAsync();
  assert.deepEqual(search.results.value, []);
});

test('SS-3 后端繁忙等失败铺开到错误态且不残留上一次结果', async t => {
  t.mock.timers.enable({apis: ['setTimeout']});
  const calls = stubSearch(t);
  const search = useSidebarSessionSearch();

  search.query.value = '登录';
  await nextTick();
  t.mock.timers.tick(250);
  calls[0]!.resolve({ok: true, data: [hit('s-1', ['9001'])]});
  await flushAsync();
  assert.equal(search.results.value.length, 1);

  search.query.value = '登录超时';
  await nextTick();
  t.mock.timers.tick(250);
  calls[1]!.resolve({ok: false, error: '当前搜索繁忙，请稍后重试'});
  await flushAsync();

  assert.deepEqual(search.results.value, [], '失败时不得留着上一次的命中列表');
  assert.equal(search.error.value, '当前搜索繁忙，请稍后重试');
  assert.equal(search.loading.value, false);
});

interface NavHarness {
  nav: ReturnType<typeof useSessionSearchNav>;
  localSessions: Ref<ChatSession[]>;
  localActiveId: Ref<string | null>;
  scrollTargets: string[];
  selectCalls: Array<{id: string; skipInitialScroll?: boolean}>;
  autoScrollDisabled: number;
}

function mountNav(initial: {sessions?: ChatSession[]; activeId?: string | null} = {}): NavHarness {
  const localSessions = ref<ChatSession[]>(initial.sessions ?? []);
  const localActiveId = ref<string | null>(initial.activeId ?? null);
  const scrollTargets: string[] = [];
  const selectCalls: Array<{id: string; skipInitialScroll?: boolean}> = [];
  const harness = {autoScrollDisabled: 0};
  const messagesContainerRef = ref<any>({
    scrollToMessage: (messageId: string): boolean => {
      scrollTargets.push(messageId);
      return true;
    },
  });
  const nav = useSessionSearchNav({
    localSessions: localSessions as any,
    localActiveId: localActiveId as any,
    currentActiveSession: computed(() => localSessions.value.find(s => s.id === localActiveId.value) ?? null),
    messagesContainerRef,
    selectSession: async (id, options) => {
      selectCalls.push({id, skipInitialScroll: options?.skipInitialScroll});
      localActiveId.value = id;
    },
    closeSubPanel: () => undefined,
    selectSubSession: async () => undefined,
    disableAutoScroll: () => {
      harness.autoScrollDisabled += 1;
    },
  });
  return {
    nav,
    localSessions,
    localActiveId,
    scrollTargets,
    selectCalls,
    get autoScrollDisabled() {
      return harness.autoScrollDisabled;
    },
  } as NavHarness;
}

test('NS-1 命中 ID 转升序、默认落最新一处，且切入会话时跳过默认吸底', async () => {
  const ctx = mountNav();
  // 后端下发顺序为最新在前：3003 最新，3001 最早。
  await ctx.nav.openSearchResult(hit('s-1', ['3003', '3001', '3002']), '登录');

  assert.deepEqual(ctx.nav.searchNav.value?.matchedMessageIds, ['3002', '3001', '3003']);
  assert.equal(ctx.nav.searchNav.value?.currentIndex, 2, '默认定位最新一处命中');
  assert.equal(ctx.nav.highlightedMessageId.value, '3003');
  assert.deepEqual(ctx.selectCalls, [{id: 's-1', skipInitialScroll: true}], '定位必须接管滚动落点');
  assert.deepEqual(ctx.scrollTargets, ['3003']);
  assert.ok(ctx.autoScrollDisabled >= 1, '定位前必须主动退出自动吸底');
});

test('NS-2 仅标题命中（无消息命中）不显示导航条且按正常路径打开会话', async () => {
  const ctx = mountNav();
  await ctx.nav.openSearchResult(hit('s-title', []), '标题');

  assert.equal(ctx.nav.searchNav.value, null, '仅标题命中不得显示 N/M 导航条');
  assert.equal(ctx.nav.highlightedMessageId.value, null);
  assert.deepEqual(ctx.selectCalls, [{id: 's-title', skipInitialScroll: undefined}]);
  assert.deepEqual(ctx.scrollTargets, []);
});

test('NS-3 仅 1 处命中时上一处/下一处无动作（对应按钮置灰）', async () => {
  const ctx = mountNav();
  await ctx.nav.openSearchResult(hit('s-1', ['4001']), '甲');

  assert.equal(ctx.nav.searchNav.value?.matchedMessageIds.length, 1);
  assert.equal(ctx.nav.searchNav.value?.currentIndex, 0);

  ctx.nav.navigatePrev();
  ctx.nav.navigateNext();
  await flushAsync();

  assert.equal(ctx.nav.searchNav.value?.currentIndex, 0);
  assert.equal(ctx.nav.highlightedMessageId.value, '4001');
  assert.deepEqual(ctx.scrollTargets, ['4001']);
});

test('NS-4 多处命中时上下切换首尾循环并同步高亮', async () => {
  const ctx = mountNav();
  await ctx.nav.openSearchResult(hit('s-1', ['5002', '5001']), '甲');
  assert.equal(ctx.nav.highlightedMessageId.value, '5002');

  ctx.nav.navigatePrev();
  await flushAsync();
  assert.equal(ctx.nav.searchNav.value?.currentIndex, 0);
  assert.equal(ctx.nav.highlightedMessageId.value, '5001');

  ctx.nav.navigatePrev();
  await flushAsync();
  assert.equal(ctx.nav.searchNav.value?.currentIndex, 1, '已是最早一处再上一处应循环到最新');
  assert.equal(ctx.nav.highlightedMessageId.value, '5002');
});

test('NS-5 目标不在首屏时按游标补拉历史页，命中即停并保留新游标', async t => {
  const pages: Record<string, FetchResult<any>> = {
    c1: {
      ok: true,
      data: {
        promptCards: [],
        messages: [],
        turns: {},
        turnViews: {
          t1: {
            sessionId: 's-1',
            turnId: 't1',
            status: 'COMPLETED',
            viewVersion: 1,
            blocks: [],
            userMessage: '登录超时排查',
            userMessageId: '3001',
          },
        },
        nextCursor: 'c2',
        hasMore: true,
      },
    },
    c2: {
      ok: true,
      data: {promptCards: [], messages: [], turns: {}, turnViews: {}, nextCursor: null, hasMore: false},
    },
  };
  const cursors: string[] = [];
  t.mock.method(chatApi, 'fetchSessionMessages', async (_id: string, cursor?: string | null) => {
    cursors.push(String(cursor));
    return pages[String(cursor)]!;
  });

  const target = session('s-1', {messages: [], hasMoreMessages: true, nextMessageCursor: 'c1'});
  const ctx = mountNav({sessions: [target], activeId: 's-1'});
  await ctx.nav.openSearchResult(hit('s-1', ['3001']), '登录');

  assert.deepEqual(cursors, ['c1'], '命中落在第一页后不得继续往下翻页');
  assert.ok(
    target.messages.some(message => String(message.serverMessageId ?? '') === '3001'),
    '补拉页的用户消息必须并入会话消息序列',
  );
  assert.equal(target.hasMoreMessages, true);
  assert.equal(target.nextMessageCursor, 'c2');
  assert.deepEqual(ctx.scrollTargets, ['3001']);
  assert.equal(ctx.nav.searchNav.value?.locating, false);
});

test('NS-6 切走会话清除导航态，切回同一会话保留', async () => {
  const ctx = mountNav();
  await ctx.nav.openSearchResult(hit('s-1', ['6001', '6002']), '甲');

  ctx.nav.handleBeforeSwitchSession('s-1');
  assert.notEqual(ctx.nav.searchNav.value, null, '同一会话内的跳转不得清除导航态');

  ctx.nav.handleBeforeSwitchSession('s-2');
  assert.equal(ctx.nav.searchNav.value, null, '切到其它会话必须收起旧会话的定位条');
  assert.equal(ctx.nav.highlightedMessageId.value, null);

  ctx.nav.clearSearchNav();
  assert.equal(ctx.nav.searchNav.value, null);
});

test('UH-1 会话用户消息历史首屏转为旧→新顺序，向上滚动分页前置拼入且去重', async t => {
  const pages: Record<string, FetchResult<SessionUserMessagePageVO>> = {
    '': {
      ok: true,
      data: {
        records: [
          {messageId: '1004', turnId: '4', text: '最新提问', truncated: false, imageCount: 0, attachmentCount: 0, attachmentNames: [], schemaKinds: [], isSupplement: false, createTime: '2026-12-27T01:04:00Z'},
          {messageId: '1003', turnId: '3', text: '第三条提问', truncated: false, imageCount: 1, attachmentCount: 0, attachmentNames: [], schemaKinds: [], isSupplement: true, createTime: '2026-12-27T01:03:00Z'},
        ],
        nextCursor: '1003',
        hasMore: true,
        total: 4,
      },
    },
    '1003': {
      ok: true,
      data: {
        records: [
          {messageId: '1002', turnId: '2', text: '第二条提问', truncated: false, imageCount: 0, attachmentCount: 1, attachmentNames: ['doc.pdf'], schemaKinds: [], isSupplement: false, createTime: '2026-12-27T01:02:00Z'},
          {messageId: '1001', turnId: '1', text: '最早提问', truncated: false, imageCount: 0, attachmentCount: 0, attachmentNames: [], schemaKinds: ['code_review'], isSupplement: false, createTime: '2026-12-27T01:01:00Z'},
        ],
        nextCursor: null,
        hasMore: false,
        total: 4,
      },
    },
  };
  t.mock.method(chatApi, 'fetchSessionUserMessages', async (_sid: string | number, cursor?: string | null) => {
    return pages[cursor ?? '']!;
  });

  const history = useSessionUserHistory(2);
  const ok = await history.loadInitial('s-1');
  assert.equal(ok, true);
  assert.equal(history.total.value, 4);
  assert.equal(history.hasMore.value, true);
  assert.deepEqual(history.items.value.map(i => i.messageId), ['1003', '1004'], '默认按旧→新排列以便最底为最新');

  const added = await history.loadOlder();
  assert.equal(added, 2);
  assert.equal(history.hasMore.value, false);
  assert.deepEqual(history.items.value.map(i => i.messageId), ['1001', '1002', '1003', '1004'], '更早一页前置拼入保持时间升序');

  // 无更多时再次触顶加载直接返回 0
  assert.equal(await history.loadOlder(), 0);
});
