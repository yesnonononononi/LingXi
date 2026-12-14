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
import {computed, effectScope, ref} from 'vue';
import {createPinia, setActivePinia} from 'pinia';
import {AgentAPI} from '../src/services/agent';
import {usePendingChatQueue} from '../src/views/chat/usePendingChatQueue';
import {useChatSending} from '../src/views/chat/useChatSending';
import {moveInOrder} from '../src/utils/pendingOrder';
import type {ChatSession} from '../src/types/chat';
import type {ChatCommand} from '../src/services/dto/chat_command';
import {useToast} from '../src/composables/useToast';

function takeToast(): string | undefined {
  const {toasts, dismiss} = useToast();
  const message = toasts.value[toasts.value.length - 1]?.message;
  for (const item of [...toasts.value]) dismiss(item.id);
  return message;
}

test.beforeEach(() => takeToast());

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
    assert.equal(takeToast(), '撤回失败');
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

const queuedEntry = (id: string, input: string) =>
  ({id, input, dispatching: false, attachments: [], status: 'PENDING' as const});

/**
 * 占位的撤销判据：只认「受理成功之后发出的那次回查」。
 *
 * <p>实测故障：发送后占位先消失、几百毫秒后队列条目才补上。成因是受理回执一到就撤占位，
 * 而补齐条目的那次 GET 还在路上。契约因此收紧成三条，缺一条界面就会空一帧。</p>
 */
test('入队占位：点击即出现，只有交接之后的那次回查才撤', async t => {
  const sessionId = ref<string | null>('s1');
  let entries: unknown[] = [];
  t.mock.method(AgentAPI, 'pendingCommands', async () => ({
    code: 1, data: {paused: false, failure: null, entries},
  }));

  const scope = effectScope();
  const queue = scope.run(() => usePendingChatQueue(sessionId))!;
  try {
    await settle();
    queue.beginLocalEnqueue('排队中的文本');
    assert.equal(queue.placeholder.value, '排队中的文本', '点击那一刻就必须有实物可看');

    // 回执未到：此刻的快照是旧队列，撤占位就会「先清后补」。
    entries = [queuedEntry('old', '上一条')];
    await queue.refresh();
    assert.equal(queue.placeholder.value, '排队中的文本', '交接前的快照不许撤占位');

    // 受理成功：交接出去，占位活到下一个快照回来为止。
    queue.confirmLocalEnqueue();
    entries = [queuedEntry('old', '上一条'), queuedEntry('p1', '排队中的文本')];
    const inFlight = queue.refresh();
    assert.equal(queue.placeholder.value, '排队中的文本', '快照没回来之前不许撤');
    await inFlight;
    assert.equal(queue.placeholder.value, null, '快照带上真条目即换手');

    // 失败出口（finally 里那个入口）照样收得干净。
    queue.beginLocalEnqueue('取消的一条');
    queue.endLocalEnqueue();
    assert.equal(queue.placeholder.value, null);
  } finally {
    scope.stop();
  }
});

test('入队占位：已交接的占位不被发送出口撤掉 —— 否则成功路径又空一帧', async t => {
  const sessionId = ref<string | null>('s1');
  t.mock.method(AgentAPI, 'pendingCommands', async () => ({
    code: 1, data: {paused: false, failure: null, entries: []},
  }));

  const scope = effectScope();
  const queue = scope.run(() => usePendingChatQueue(sessionId))!;
  try {
    await settle();
    queue.beginLocalEnqueue('排队中的文本');
    queue.confirmLocalEnqueue();
    queue.endLocalEnqueue();
    assert.equal(queue.placeholder.value, '排队中的文本', '交接之后由快照撤，发送收尾不能插手');
  } finally {
    scope.stop();
  }
});

test('入队占位：交接前发出的在途回查不算交接凭据', async t => {
  const sessionId = ref<string | null>('s1');
  let release!: () => void;
  let entries: unknown[] = [];
  t.mock.method(AgentAPI, 'pendingCommands', async () => {
    await new Promise<void>(r => { release = r; });
    return {code: 1, data: {paused: false, failure: null, entries}};
  });

  const scope = effectScope();
  const queue = scope.run(() => usePendingChatQueue(sessionId))!;
  try {
    // 首个回查（watch 触发）在途，此时才交接：它带回的旧队列不能当换手点。
    await settle();
    queue.beginLocalEnqueue('排队中的文本');
    queue.confirmLocalEnqueue();
    release();
    await settle();
    assert.equal(queue.placeholder.value, '排队中的文本', '交接前发出的请求拿到的是旧快照');
  } finally {
    scope.stop();
  }
});

test('发送链路：先交接占位再回查，收尾只兜底未交接的出口', () => {
  const chatViewPath = fileURLToPath(new URL('../src/views/chat/useChatView.ts', import.meta.url));
  const source = readFileSync(chatViewPath, 'utf8');
  const branch = source.slice(source.indexOf("if ('pendingId' in acceptance)"));
  const confirmPos = branch.indexOf('confirmLocalEnqueue()');
  const refreshPos = branch.indexOf('pendingQueue.refresh(');
  assert.ok(confirmPos > 0 && refreshPos > confirmPos, '交接必须排在回查之前：先交接，回查才有资格撤占位');
});

/**
 * 「只动入队分支，别拆安全网」的边界契约。
 *
 * <p>入队不依赖事件流（回执自带 pendingId，渲染靠随后的 GET），所以预期入队时只做一次
 * 300ms 的短等待；而直投**必须**保留长等待 + 重挂重试 —— 未就绪就直投会丢首帧事件。</p>
 */
test('预期入队只做短等待；直投仍用宿主默认超时与重挂重试', async t => {
  setActivePinia(createPinia());
  const session = ref<ChatSession>({id: 's1', runStatus: 'RUNNING'} as ChatSession);
  const timeouts: (number | undefined)[] = [];
  let reconnects = 0;
  const sending = useChatSending({
    currentActiveSession: computed(() => session.value),
    ensureSubscribed: async (_sessionId: string, timeoutMs?: number) => {
      timeouts.push(timeoutMs);
      return true;
    },
    reconnectStream: () => { reconnects += 1; },
    reconcileSessionAfterStream: async () => {},
    scrollToBottomForce: () => {},
  });
  t.mock.method(AgentAPI, 'acceptCommand', async () => ({
    code: 1, data: {sessionId: 's1', pendingId: 'p1'}, errMsg: null,
  }));
  const command = {input: '在跑的会话再发一条', sessionId: 's1'} as unknown as ChatCommand;

  await sending.handleSendMessage(command, {expectQueued: true});
  await sending.handleSendMessage(command);

  assert.equal(timeouts[0], 300, '预期入队：只等 300ms，超时也照发');
  assert.equal(timeouts[1], undefined, '直投：仍走宿主默认的 5s 就绪等待');
  assert.equal(reconnects, 0, '就绪了就不该重挂');
});

test('预期入队但未就绪：照发受理、不重挂、不抛「通道未就绪」', async t => {
  setActivePinia(createPinia());
  const session = ref<ChatSession>({id: 's1', runStatus: 'RUNNING'} as ChatSession);
  let reconnects = 0;
  const sending = useChatSending({
    currentActiveSession: computed(() => session.value),
    ensureSubscribed: async () => false,
    reconnectStream: () => { reconnects += 1; },
    reconcileSessionAfterStream: async () => {},
    scrollToBottomForce: () => {},
  });
  t.mock.method(AgentAPI, 'acceptCommand', async () => ({
    code: 1, data: {sessionId: 's1', pendingId: 'p1'}, errMsg: null,
  }));

  const receipt = await sending.handleSendMessage(
    {input: '入队', sessionId: 's1'} as unknown as ChatCommand, {expectQueued: true});

  assert.deepEqual(receipt, {sessionId: 's1', pendingId: 'p1'});
  assert.equal(reconnects, 0, '入队路径不该为了事件流去重挂连接');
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
    assert.match(takeToast() ?? '', /队列已变化/);
  } finally {
    scope.stop();
  }
});

test('PendingChatQueuePanel 浅白卡片底色、右上角折叠按钮且折叠重展开后重建拖拽排序', () => {
  const panelPath = fileURLToPath(new URL('../src/components/chat/PendingChatQueuePanel.vue', import.meta.url));
  const panel = readFileSync(panelPath, 'utf8');

  assert.match(panel, /bg-lx-canvas-subtle\/95/, '亮色卡片背景应为浅白色令牌');
  assert.match(panel, /data-testid="pending-collapse-btn"/, '右上角缺少折叠按钮');
  assert.match(panel, /:aria-expanded="!collapsed"/);
  assert.match(panel, /t\('common\.expand'\)/);
  assert.match(panel, /t\('common\.collapse'\)/);
  assert.match(panel, /<CollapseTransition>/, '队列折叠区应使用 CollapseTransition 平滑收放');
  assert.match(panel, /watch\(\s*\(\) => list\.value\?\.\$el,[\s\S]*?sortable\?\.destroy\(\);[\s\S]*?Sortable\.create\(/,
    '折叠卸载后重新展开会挂载新 <ol>，必须监听 list.$el 重建 Sortable');
});
