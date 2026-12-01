/**
 * 待发送队列（pendingChat）回写编辑与撤销回写的回归测试。
 *
 * <p>验证契约：</p>
 * <ol>
 *   <li>{@code usePendingChatQueue.cancel} 成功返回 {@code true}，失败返回 {@code false}；</li>
 *   <li>{@code ChatView} 在撤销按钮左侧渲染 {@code pending-edit-btn}（含 SVG 图标），
 *       且编辑与撤销按钮都通过 {@code handlePendingRestore} 在撤销成功后将原文回写输入框并聚焦；
 *       附件先取字节再撤销 —— 反了就只剩文字。</li>
 * </ol>
 */
import assert from 'node:assert/strict';
import test from 'node:test';
import {readFileSync} from 'node:fs';
import {fileURLToPath} from 'node:url';
import {effectScope, ref} from 'vue';
import {AgentAPI} from '../src/services/agent';
import {usePendingChatQueue} from '../src/views/chat/usePendingChatQueue';
import {moveInOrder} from '../src/utils/pendingOrder';

const ls = new Map<string, string>();
(globalThis as any).window ??= {
  setTimeout: () => 0,
  clearTimeout: () => {},
  matchMedia: () => ({matches: false}),
  addEventListener: () => {},
  removeEventListener: () => {},
};
(globalThis as any).localStorage ??= {
  getItem: (k: string) => (ls.has(k) ? ls.get(k)! : null),
  setItem: (k: string, v: string) => { ls.set(k, String(v)); },
  removeItem: (k: string) => { ls.delete(k); },
};

const tick = () => new Promise<void>(r => setImmediate(r));
const settle = async (rounds = 6) => { for (let i = 0; i < rounds; i++) await tick(); };

test('usePendingChatQueue.cancel 成功返回 true，失败返回 false', async t => {
  const sessionId = ref<string | null>('s1');
  t.mock.method(AgentAPI, 'pendingCommands', async () => ({
    code: 1,
    data: {
      paused: false, failure: null,
      entries: [{id: 'p1', input: 'hello', dispatching: false, attachments: [], status: 'PENDING' as const}],
    },
  }));

  let shouldFail = false;
  t.mock.method(AgentAPI, 'cancelPendingCommand', async () => {
    if (shouldFail) return {code: 0, errMsg: '撤回失败', data: undefined};
    return {code: 1, data: undefined};
  });

  const scope = effectScope();
  const queue = scope.run(() => usePendingChatQueue(sessionId))!;
  try {
    await settle();
    assert.equal(await queue.cancel('p1'), true);
    shouldFail = true;
    assert.equal(await queue.cancel('p1'), false);
    assert.equal(queue.error.value, '撤回失败');
  } finally {
    scope.stop();
  }
});

test('ChatView 待发送队列在撤销左侧提供 SVG 编辑图标；编辑走原位更新，撤销才移除并回填', () => {
  const chatViewPath = fileURLToPath(new URL('../src/views/chat/ChatView.vue', import.meta.url));
  const chatView = readFileSync(chatViewPath, 'utf8');
  const queuePanelPath = fileURLToPath(new URL('../src/components/chat/PendingChatQueuePanel.vue', import.meta.url));
  const queuePanel = readFileSync(queuePanelPath, 'utf8');

  const editPos = queuePanel.indexOf('data-testid="pending-edit-btn"');
  const cancelPos = queuePanel.indexOf('data-testid="pending-cancel-btn"');
  assert.ok(editPos > 0, '缺少 pending-edit-btn');
  assert.ok(cancelPos > editPos, 'pending-edit-btn 必须位于 pending-cancel-btn 左侧');

  const editSnippet = queuePanel.slice(queuePanel.lastIndexOf('<button', editPos), cancelPos);
  assert.match(editSnippet, /<svg\b/);
  assert.match(editSnippet, /@click="emit\('edit', entry\)"/);
  assert.doesNotMatch(editSnippet, /restore/,
    '编辑不能走撤销：撤销会删掉磁盘附件，用户点发送就得把图重传一遍');

  const cancelSnippet = queuePanel.slice(cancelPos, cancelPos + 800);
  assert.match(cancelSnippet, /@click="emit\('restore', entry\)"/);

  assert.match(chatView, /@edit="handlePendingEdit"/);
  assert.match(chatView, /@restore="handlePendingRestore"/);

  // 撤销路径的附件必须在撤销之前取字节：撤销会把磁盘上的附件一起删掉。
  assert.match(
    chatView,
    /const handlePendingRestore = async \(entry: PendingTaskEntry\): Promise<void> => \{[\s\S]*?pendingQueue\.attachmentFiles\(entry\)[\s\S]*?pendingQueue\.cancel\(entry\.id\)[\s\S]*?if \(!cancelled\) return;[\s\S]*?inputAreaRef\.value\?\.setInputText\(entry\.input\);[\s\S]*?setAttachedImages\([\s\S]*?\)[\s\S]*?focusInput\?\.\(\);/,
  );

  // 编辑只回填、不撤销；那条要一直留在队列里等 PUT 更新。
  // 顺序：先取字节 → 上传成草稿图片（拿到 id 才能建配对表）→ 回填正文。
  assert.match(
    chatView,
    /const handlePendingEdit = async \(entry: PendingTaskEntry\): Promise<void> => \{[\s\S]*?pendingQueue\.attachmentFiles\(entry\)[\s\S]*?setAttachedImages\([\s\S]*?setInputText\(entry\.input\)[\s\S]*?\n\};/,
  );
  const editBody = chatView.slice(chatView.indexOf('const handlePendingEdit'));
  assert.doesNotMatch(editBody.slice(0, editBody.indexOf('\n};')),
    /pendingQueue\.cancel\(/, '编辑不能撤销这条待发送消息');
});

test('moveInOrder 的边界：队首、队尾、原地、越界都不能丢项或串位', () => {
  const ids = ['a', 'b', 'c', 'd'];
  assert.deepEqual(moveInOrder(ids, 0, 2), ['b', 'c', 'a', 'd']);
  assert.deepEqual(moveInOrder(ids, 3, 0), ['d', 'a', 'b', 'c']);
  assert.deepEqual(moveInOrder(ids, 1, 1), ids);
  assert.deepEqual(moveInOrder(ids, 0, 9), ids, '越界下标不许动数据');
  assert.deepEqual(ids, ['a', 'b', 'c', 'd'], '不能就地改入参：快照是权威，不能顺手被改');
});

test('usePendingChatQueue.sendNow 只报一次「立即发送」：提交 dispatch 后回查快照', async t => {
  const sessionId = ref<string | null>('s1');
  let dispatched = 0;
  t.mock.method(AgentAPI, 'pendingCommands', async () => ({
    code: 1,
    data: {
      paused: false, failure: null,
      entries: [{id: 'p1', input: 'hello', dispatching: false, attachments: [], status: 'PENDING' as const}],
    },
  }));
  t.mock.method(AgentAPI, 'dispatchPendingCommandNow', async () => {
    dispatched += 1;
    return {code: 1, data: undefined};
  });

  const scope = effectScope();
  const queue = scope.run(() => usePendingChatQueue(sessionId))!;
  try {
    await settle();
    assert.equal(await queue.sendNow(), true);
    assert.equal(dispatched, 1, '立即发送不传 pendingId：队头由后端判定');
  } finally {
    scope.stop();
  }
});

test('立即发送按钮只挂在队头且仅对可派发（PENDING）的行渲染', () => {
  const panelPath = fileURLToPath(new URL('../src/components/chat/PendingChatQueuePanel.vue', import.meta.url));
  const panel = readFileSync(panelPath, 'utf8');
  const sendNowPos = panel.indexOf('data-testid="pending-send-now-btn"');
  assert.ok(sendNowPos > 0, '缺少 pending-send-now-btn');
  const snippet = panel.slice(panel.lastIndexOf('<button', sendNowPos), panel.indexOf('pending-confirm-btn'));
  assert.match(snippet, /index === 0/, '只允许队头一条显示立即发送');
  assert.match(snippet, /entry\.status === 'PENDING'/, '待确认 / 暂停的行不显示立即发送');
  assert.match(snippet, /@click="pendingQueue\.sendNow\(\)"/);
  assert.match(snippet, /<svg\b/, '箭头用 svg 渲染，不用文字字符');
});

test('usePendingChatQueue.reorder 提交全量顺序并回查真实快照', async t => {
  const sessionId = ref<string | null>('s1');
  let entries = [
    {id: 'p1', input: 'A', dispatching: false, attachments: [], status: 'PENDING' as const},
    {id: 'p2', input: 'B', dispatching: false, attachments: [], status: 'PENDING' as const},
  ];
  t.mock.method(AgentAPI, 'pendingCommands', async () => ({
    code: 1, data: {paused: false, failure: null, entries},
  }));
  let submitted: string[] = [];
  let shouldFail = false;
  t.mock.method(AgentAPI, 'reorderPendingCommands', async (_sessionId: string, ids: string[]) => {
    submitted = ids;
    if (shouldFail) return {code: 0, errMsg: '队列已变化，请重新调整顺序', data: undefined};
    entries = [entries[1], entries[0]];
    return {code: 1, data: undefined};
  });

  const scope = effectScope();
  const queue = scope.run(() => usePendingChatQueue(sessionId))!;
  try {
    await settle();
    assert.equal(await queue.reorder(['p2', 'p1']), true);
    assert.deepEqual(submitted, ['p2', 'p1'], '提交的是整条队列的顺序，不是「插到某条之前」');
    assert.deepEqual(queue.snapshot.value?.entries.map(entry => entry.id), ['p2', 'p1'],
      '重排后必须回查快照：名次不在本地自己算');

    shouldFail = true;
    assert.equal(await queue.reorder(['p1', 'p2']), false);
    assert.match(queue.error.value, /队列已变化/);
  } finally {
    scope.stop();
  }
});
