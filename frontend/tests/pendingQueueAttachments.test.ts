/**
 * 待发送队列 Phase 3：图片排队、缩略图、单条「继续」、事件驱动刷新。
 *
 * <p>这里钉的是三件会**静默**坏掉的事：</p>
 * <ol>
 *   <li>刷新时机 —— 主路径是后端 {@code PENDING_QUEUE_CHANGED} 事件；兜底轮询只防丢事件，
 *       按秒轮询等于白刷请求，而事件到了不立刻回查就是「点了没反应」；</li>
 *   <li>缩略图地址 —— 少了 `/a` 前缀或没带会话/任务 id，图片永远 404，面板只剩破图；</li>
 *   <li>入队是否真的把图片交出去、成功后是否清空已选附件 —— 漏了就是「图没发出去，
 *       但输入框也被清空了」，用户得重新挑图。</li>
 * </ol>
 */
import assert from 'node:assert/strict';
import test from 'node:test';
import {readFileSync} from 'node:fs';
import {fileURLToPath} from 'node:url';
import {effectScope, ref} from 'vue';
import {AgentAPI} from '../src/services/agent';
import {usePendingChatQueue} from '../src/views/chat/usePendingChatQueue';
import {SessionEventStream} from '../src/views/chat/sessionEventStream';
import {PENDING_QUEUE_CHANGED, type PendingQueueChanged} from '../src/types/pendingQueue';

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
const settle = async (rounds = 8) => { for (let i = 0; i < rounds; i++) await tick(); };

/** 真实雪花造型的会话 id：前端一切 id 校验都按字符串正则做，用短数字验不出精度问题。 */
const ROOT = '2124406836709982208';
const OTHER = '2124406836709982209';

const entry = (id: string, status: 'PENDING' | 'PAUSED' | 'AWAITING_CONFIRM' = 'PENDING') => ({
  id, input: `内容 ${id}`, dispatching: false, status,
  attachments: [{id: `${id}a1`, name: 'a.png'}],
});

test('队列变化靠 SSE 事件回查：兜底轮询 60s 一次，事件立即生效', async t => {
  const sessionId = ref<string | null>('s1');
  let entries: ReturnType<typeof entry>[] = [];
  let calls = 0;
  t.mock.method(AgentAPI, 'pendingCommands', async () => {
    calls++;
    return {code: 1, data: {paused: false, failure: null, entries}};
  });
  t.mock.timers.enable({apis: ['setTimeout']});

  const scope = effectScope();
  const queue = scope.run(() => usePendingChatQueue(sessionId))!;
  try {
    await settle();
    assert.equal(calls, 1, '进入会话立刻拉一次，不等第一个间隔');

    t.mock.timers.tick(59999);
    await settle();
    assert.equal(calls, 1, '兜底间隔没到就不打请求：队列变化由事件驱动，不靠按秒轮询');

    // 后端把排队的那条派发出去了：事件到了必须立刻回查，而不是等兜底。
    entries = [entry('p1')];
    queue.onQueueChanged({sessionId: 's1'});
    await settle();
    assert.equal(calls, 2, '本会话的队列事件必须立刻回查');
    assert.equal(queue.snapshot.value?.entries.length, 1);

    queue.onQueueChanged({sessionId: 's2'});
    await settle();
    assert.equal(calls, 2, '别的会话的队列变化与本会话无关');

    t.mock.timers.tick(1);
    await settle();
    assert.equal(calls, 3, '事件不能重排兜底定时器：兜底是丢了事件时唯一的对齐手段');
  } finally {
    scope.stop();
  }
});
test('队列事件经过真实 SSE 入口独立路由：会话不符与损坏载荷被忽略，不进 AgentEvent 通道', async context => {
  let controller!: ReadableStreamDefaultController<Uint8Array>;
  const body = new ReadableStream<Uint8Array>({start(value) { controller = value; }});
  context.mock.method(AgentAPI, 'subscribeSessionEvents',
    async () => new Response(body, {headers: {'Content-Type': 'text/event-stream'}}));
  const queueEvents: PendingQueueChanged[] = [];
  const chat: string[] = [];
  const stream = new SessionEventStream({
    onEvent: event => chat.push(event.type),
    onConnectionClosed: () => {},
    onPendingQueueChanged: event => queueEvents.push(event),
    scheduleRetry: () => 0,
    cancelRetry: () => {},
  });
  context.after(() => { stream.close(); try { controller.close(); } catch { /* 已关 */ } });
  stream.acquire(ROOT);
  await settle();
  const frame = (name: string, data: unknown) =>
    new TextEncoder().encode(`event: ${name}\ndata: ${JSON.stringify(data)}\n\n`);
  controller.enqueue(frame('READY', {rootSessionId: ROOT}));
  controller.enqueue(frame(PENDING_QUEUE_CHANGED, {sessionId: ROOT}));
  controller.enqueue(frame(PENDING_QUEUE_CHANGED, {sessionId: OTHER}));
  // 数字 id 是契约错误：雪花 ID 必须按字符串下发，否则前端精度截断后对不上任何会话。
  controller.enqueue(frame(PENDING_QUEUE_CHANGED, {sessionId: Number(ROOT)}));
  await settle();
  assert.deepEqual(queueEvents, [{sessionId: ROOT}]);
  assert.deepEqual(chat, [], '命名业务事件不得流进框架 AgentEvent 通道');
});

test('confirm 走单条继续接口，不碰队列级 resume', async t => {
  const sessionId = ref<string | null>('s1');
  t.mock.method(AgentAPI, 'pendingCommands', async () => ({
    code: 1, data: {paused: false, failure: null, entries: [entry('p1', 'AWAITING_CONFIRM')]},
  }));
  const confirmed: string[][] = [];
  t.mock.method(AgentAPI, 'confirmPendingCommand', async (owner: string, id: string) => {
    confirmed.push([owner, id]);
    return {code: 1, data: undefined};
  });
  const resumed = t.mock.method(AgentAPI, 'resumePendingCommands', async () => ({code: 1, data: undefined}));

  const scope = effectScope();
  const queue = scope.run(() => usePendingChatQueue(sessionId))!;
  try {
    await settle();
    assert.equal(await queue.confirm('p1'), true);
    assert.deepEqual(confirmed, [['s1', 'p1']]);
    assert.equal(resumed.mock.callCount(), 0, '单条继续不能变成整队放行');
  } finally {
    scope.stop();
  }
});

test('缩略图地址按会话 / 任务 / 附件拼，走 /a 前缀', async t => {
  const sessionId = ref<string | null>('s1');
  t.mock.method(AgentAPI, 'pendingCommands', async () => ({
    code: 1, data: {paused: false, failure: null, entries: []},
  }));

  const scope = effectScope();
  const queue = scope.run(() => usePendingChatQueue(sessionId))!;
  try {
    await settle();
    assert.equal(queue.attachmentUrl('p1', 'a1'),
      '/a/completion/s1/pending/p1/attachments/a1');
  } finally {
    scope.stop();
  }
});

test('attachmentFiles 按附件逐个取字节，配对附件 id，读失败的那张跳过而不是整体失败', async t => {
  const sessionId = ref<string | null>('s1');
  t.mock.method(AgentAPI, 'pendingCommands', async () => ({
    code: 1, data: {paused: false, failure: null, entries: []},
  }));
  const fetched: string[] = [];
  t.mock.method(globalThis, 'fetch', async (url: string) => {
    fetched.push(String(url));
    if (String(url).endsWith('bad')) return {ok: false, blob: async () => new Blob([])};
    return {ok: true, blob: async () => new Blob([new Uint8Array([1, 2, 3])], {type: 'image/png'})};
  });

  const scope = effectScope();
  const queue = scope.run(() => usePendingChatQueue(sessionId))!;
  try {
    await settle();
    const restored = await queue.attachmentFiles({
      id: 'p1', input: '带图', dispatching: false, status: 'PENDING',
      attachments: [
        {id: 'a1', name: 'a.png', extension: 'png', kind: 'image', mime: 'image/png', sizeBytes: 3},
        {id: 'bad', name: 'bad.png', extension: 'png', kind: 'image', mime: 'image/png', sizeBytes: 3},
        {id: 'doc1', name: 'spec.pdf', extension: 'pdf', kind: 'document', mime: 'application/pdf', sizeBytes: 1024},
      ],
    });
    assert.equal(fetched.length, 2);
    assert.equal(restored.length, 1, '读不到的那张只是少一张，不能让整个回填失败');
    // 配对不能丢：提交时要按 File 对象反推「用户还留着哪个附件 id」，丢了对不上号。
    assert.equal(restored[0].id, 'a1');
    assert.equal(restored[0].file.name, 'a.png');
    assert.equal(restored[0].file.type, 'image/png');
    assert.equal(restored[0].file.size, 3);
  } finally {
    scope.stop();
  }
});

test('update 走 PUT，带上保留的附件 id、新图与整笔覆盖的模型/执行体/计划模式', async t => {
  const sessionId = ref<string | null>('s1');
  t.mock.method(AgentAPI, 'pendingCommands', async () => ({
    code: 1, data: {paused: false, failure: null, entries: [entry('p1')]},
  }));
  const calls: any[] = [];
  t.mock.method(AgentAPI, 'updatePendingCommand', async (_sessionId: string, id: string, change: any) => {
    calls.push({id, change});
    return {code: 1, data: undefined};
  });
  const cancelled = t.mock.method(AgentAPI, 'cancelPendingCommand', async () => ({code: 1, data: undefined}));

  const scope = effectScope();
  const queue = scope.run(() => usePendingChatQueue(sessionId))!;
  try {
    await settle();
    const added = new File([new Uint8Array([9])], 'new.png', {type: 'image/png'});
    assert.equal(await queue.update('p1', {
      input: '改过的文本', keepAttachmentIds: ['a1'], images: [added],
      mode: 'plan', modelId: '31', agentId: 7,
    }), true);
    assert.equal(calls.length, 1);
    assert.equal(calls[0].id, 'p1');
    assert.deepEqual(calls[0].change, {
      input: '改过的文本', keepAttachmentIds: ['a1'], images: [added],
      mode: 'plan', modelId: '31', agentId: 7,
    });
    assert.equal(cancelled.mock.callCount(), 0, '原位修改不能退化成撤销');
  } finally {
    scope.stop();
  }
});

test('update 失败时返回 false 并把后端文案暴露给面板', async t => {
  const sessionId = ref<string | null>('s1');
  t.mock.method(AgentAPI, 'pendingCommands', async () => ({
    code: 1, data: {paused: false, failure: null, entries: [entry('p1')]},
  }));
  t.mock.method(AgentAPI, 'updatePendingCommand', async () => ({code: 0, errMsg: '这条消息正在发送', data: undefined}));

  const scope = effectScope();
  const queue = scope.run(() => usePendingChatQueue(sessionId))!;
  try {
    await settle();
    assert.equal(await queue.update('p1', {
      input: '文本', images: [], mode: 'auto', modelId: null, agentId: null,
    }), false);
    assert.equal(queue.error.value, '这条消息正在发送');
  } finally {
    scope.stop();
  }
});

test('ChatView 面板：缩略图懒加载 + 仅非 PENDING 给「继续」按钮 + 编辑态提示条', () => {
  const chatViewPath = fileURLToPath(new URL('../src/views/chat/ChatView.vue', import.meta.url));
  const chatView = readFileSync(chatViewPath, 'utf8');
  const queuePanelPath = fileURLToPath(new URL('../src/components/chat/PendingChatQueuePanel.vue', import.meta.url));
  const queuePanel = readFileSync(queuePanelPath, 'utf8');

  const thumbPos = queuePanel.indexOf('data-testid="pending-attachment-thumb"');
  assert.ok(thumbPos > 0, '缺少缩略图元素');
  // 属性顺序是 src/loading 在前、testid 在后，所以从 <img 起算，不能从 testid 往后切。
  const thumbSnippet = queuePanel.slice(queuePanel.lastIndexOf('<img', thumbPos), thumbPos + 200);
  assert.match(thumbSnippet, /loading="lazy"/, '缩略图必须懒加载：面板每秒轮询，图不能预先全拉');
  assert.match(thumbSnippet, /pendingQueue\.attachmentUrl\(entry\.id, attachment\.id\)/,
    '缩略图必须走按需接口，不能把字节塞进快照');
  // 裸 <img> 点不动：缩略图必须包在按钮里，且复用全站唯一的 ImageLightbox。
  assert.match(queuePanel, /<button[\s\S]{0,900}data-testid="pending-attachment-thumb"/,
    '缩略图必须可点击（包在 button 里），否则无法放大预览');
  assert.match(queuePanel, /<ImageLightbox[\s\S]{0,300}:open="previewOpen"/,
    '面板必须复用唯一的大图预览实现，且由 previewOpen 受控');

  const confirmPos = queuePanel.indexOf('data-testid="pending-confirm-btn"');
  assert.ok(confirmPos > 0, '缺少单条「继续」按钮');
  const confirmSnippet = queuePanel.slice(Math.max(0, confirmPos - 600),
    queuePanel.indexOf('data-testid="pending-edit-btn"'));
  assert.match(confirmSnippet, /entry\.status !== 'PENDING'/,
    'PENDING 的那条本来就会自动发，给按钮只会误导用户');
  assert.match(confirmSnippet, /pendingQueue\.confirm\(entry\.id\)/);

  // 编辑态：有可见提示 + 可取消，否则用户分不清「在改那条」还是「在发新消息」。
  assert.match(chatView, /data-testid="pending-edit-banner"/);
  assert.match(chatView, /data-testid="pending-edit-cancel"[\s\S]{0,200}@click="cancelQueuedEdit"/);
  assert.match(chatView, /:editingQueued="!!editingPending"/);
  assert.match(chatView, /:updateQueuedMessage="editingPending \? handleUpdateQueuedMessage : undefined"/);
});

test('编辑提交：保留的图按草稿图片 id 翻成附件 id，新图才作为上传追加', () => {
  const chatViewPath = fileURLToPath(new URL('../src/views/chat/ChatView.vue', import.meta.url));
  const chatView = readFileSync(chatViewPath, 'utf8');
  const start = chatView.indexOf('const handleUpdateQueuedMessage');
  assert.ok(start > 0, '缺 handleUpdateQueuedMessage');
  const body = chatView.slice(start, chatView.indexOf('\n};', start));

  // 输入区只持有草稿图片引用，所以配对表必须记「队列附件 id ↔ 草稿图片 id」，不能按 File 对象引用。
  assert.match(body, /editing\.pairs[\s\S]{0,120}?\.filter\(pair => images\.some\(image => image\.id === pair\.draftId\)\)/,
    '保留的图必须按草稿图片 id 判定');
  assert.match(body, /\.map\(pair => pair\.queueId\)/);
  assert.match(body, /images\.filter\(image => !known\.has\(image\.id\)\)/,
    '回填进来的图不能再作为新图上传一次');
  assert.match(body, /submitPendingEdit\(editing\.id, text, mode, keptAttachmentIds, added,\s*attachments\.map\(item => item\.id\)\)/);

  // 回填时必须把「队列附件 id ↔ 上传后拿到的草稿图片 id」按位置配起来。
  const editStart = chatView.indexOf('const handlePendingEdit');
  assert.ok(editStart > 0, '缺 handlePendingEdit');
  const editBody = chatView.slice(editStart, chatView.indexOf('\n};', editStart));
  assert.match(editBody, /setAttachedImages\(restored\.map\(item => item\.file\)\)/,
    '回填必须走输入区的上传通道，拿到真正的草稿图片 id');
  assert.match(editBody, /queueId: item\.id, draftId: ref\.id/);
});

test('编辑提交带上模型 / 执行体 / 计划模式，且与「发新消息」同一口径', () => {
  const chatViewPath = fileURLToPath(new URL('../src/views/chat/ChatView.vue', import.meta.url));
  const chatView = readFileSync(chatViewPath, 'utf8');
  const useChatViewPath = fileURLToPath(new URL('../src/views/chat/useChatView.ts', import.meta.url));
  const useChatView = readFileSync(useChatViewPath, 'utf8');

  // 组件只负责算「保留哪些附件」，模型/执行体的取值交给 useChatView 的唯一口径。
  assert.match(chatView, /submitPendingEdit\(editing\.id, text, mode, keptAttachmentIds, added,\s*attachments\.map\(item => item\.id\)\)/);

  const start = useChatView.indexOf('const submitPendingEdit');
  assert.ok(start > 0, '缺 submitPendingEdit');
  const body = useChatView.slice(start, useChatView.indexOf('\n  };', start));
  assert.match(body, /mode,/);
  assert.match(body, /modelId: resolveModelId\(\) \|\| null/,
    '模型必须走 resolveModelId，否则编辑期间换的模型不生效');
  assert.match(body, /agentId: toServerId\(userConfig\.agentId\)/,
    '执行体雪花 ID 必须整串下发，不得转成 number');

  // 单一真源：buildCommand 也用同一个函数，别在发送路径上再写一遍三元表达式。
  assert.match(useChatView, /const buildCommand = [\s\S]{0,400}?modelId: resolveModelId\(\)/);
  assert.doesNotMatch(useChatView, /modelId: userConfig\.agentId \|\| localSelectedTeamId\.value/,
    '模型选择规则只能在 resolveModelId 里写一次');
});

test('ChatInputArea：入队时把图片一起交出去，成功后清空已选附件', () => {
  const inputAreaPath = fileURLToPath(new URL('../src/components/chat/ChatInputArea.vue', import.meta.url));
  const source = readFileSync(inputAreaPath, 'utf8');

  assert.match(source,
    /submitQueued\(props\.queueMessage, combinedText, draft\.mode, images, \[\]\)/,
    '入队必须带 images 与文档附件列表，否则排队的附件永远发不出去');
  assert.match(source,
    /const submitQueued = [\s\S]{0,900}?clearImageAttachments\(\);/,
    '入队成功后必须清空已选附件，否则下一条消息会莫名其妙带上上一张图');
  assert.doesNotMatch(source,
    /attachments\.value\.length === 0 &&/,
    '「有附件就不能入队」是本次要拆掉的限制');
});

test('ChatInputArea：编辑态的提交排在入队与发送之前', () => {
  const inputAreaPath = fileURLToPath(new URL('../src/components/chat/ChatInputArea.vue', import.meta.url));
  const source = readFileSync(inputAreaPath, 'utf8');

  const editBranch = source.indexOf('if (props.editingQueued && props.updateQueuedMessage)');
  const queueBranch = source.indexOf('if (props.isSending || props.queueMessage)');
  assert.ok(editBranch > 0, '缺编辑态分支');
  assert.ok(queueBranch > editBranch, '编辑分支必须先命中，否则会新增第二条队列消息');
  assert.match(source,
    /props\.editingQueued && props\.updateQueuedMessage\) \{\s*submitQueued\(props\.updateQueuedMessage/,
    '编辑态提交必须走 updateQueuedMessage（PUT），不能落到 queueMessage');
});
