import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import {fileURLToPath} from 'node:url';
import {computed, effectScope, nextTick, ref} from 'vue';
import {createPinia, setActivePinia} from 'pinia';
import {AgentAPI} from '../src/services/agent';
import http from '../src/services/interceptor';
import {useChatExecutionControls} from '../src/views/chat/useChatExecutionControls';
import {acceptsChatEvent, applyResendAcceptance} from '../src/views/chat/chatExecutionState';
import {StreamSessionRouter} from '../src/views/chat/streamSessionRouter';
import {upsertTurnViewIntoMessages} from '../src/views/chat/blockProjection';
import {useChatHistory} from '../src/views/chat/useChatHistory';
import {chatApi} from '../src/services/chat';
import type {ChatAcceptance, ChatMessage, ChatSession, ToolCallVO} from '../src/types/chat';
import type {AgentEvent} from '../src/types/Event';
import type {TurnViewVO} from '../src/types/block';
import {useToast} from '../src/composables/useToast';

function takeToast(): string | undefined {
  const {toasts, dismiss} = useToast();
  const message = toasts.value[toasts.value.length - 1]?.message;
  for (const item of [...toasts.value]) dismiss(item.id);
  return message;
}

test.beforeEach(() => takeToast());

/** tsx 以 ESM 运行本文件：__dirname 不存在，锚定测试文件所在目录。 */
const HERE = path.dirname(fileURLToPath(import.meta.url));

const original: ChatMessage = { id: 'display-user-1', serverMessageId: '9007199254740993',
  role: 'user', turnId: '101', content: '原问题', timestamp: 1,
  attachments: [{ id: 'attachment-1', name: 'note.md', extension: 'md', kind: 'text',
    mime: 'text/markdown', sizeBytes: 12, pageCount: null }] };
function session(): ChatSession {
  return { id: '500', title: '验证会话', modelId: '7', createdAt: 1, lastActivityAt: 1, activeTools: [], runStatus: 'IDLE',
    messages: [{ ...original }, { id: 'answer-1', role: 'assistant', turnId: '101', content: '旧回答', timestamp: 2 },
      { id: 'user-2', role: 'user', turnId: '102', content: '后续问题', timestamp: 3 }],
    turns: {}, turnViews: {} };
}
function receipt(): ChatAcceptance {
  return { sessionId: '500', turnId: '103', historyRevision: '2', invalidatedTurnIds: ['101', '102'], invalidatedExecutionIds: ['901', '902'] };
}
function fixture() {
  const current = ref<ChatSession>(session());
  const scope = effectScope();
  const reconciled: string[] = [];
  let ready: (id: string) => Promise<boolean> = async () => true;
  const controls = scope.run(() => useChatExecutionControls({
    session: computed(() => current.value), isSubmitting: computed(() => false),
    ensureSubscribed: id => ready(id), reconcile: async id => { reconciled.push(id); },
    onResendAccepted: () => {},
  }))!;
  return { current, scope, controls, reconciled, setReady: (fn: typeof ready) => { ready = fn; } };
}

test('暂停识别业务失败，恢复走默认超时异步受理', async t => {
  const post = t.mock.method(http, 'post', async () => ({ code: 0, errMsg: '不能暂停' }));
  await assert.rejects(AgentAPI.suspend('500'), /不能暂停/);
  post.mock.mockImplementation(async () => '');
  await AgentAPI.suspend('500');
  post.mock.mockImplementation(async () => ({ code: 1, data: '已受理，正在恢复' }));
  await AgentAPI.resume('500');
  assert.equal(post.mock.calls.at(-1)!.arguments[0], '/a/completion/500/resume');
  assert.equal(post.mock.calls.at(-1)!.arguments[2], undefined,
    '手动恢复已统一为同步预检 + 异步派发，不再使用 timeout: 0 的无限长连接');
});

test('执行中才可暂停：定时任务会话与挂起态都不给入口', () => {
  const f = fixture();
  try {
    assert.equal(f.controls.canPause.value, false, 'IDLE 没有可暂停的执行');
    f.current.value.runStatus = 'RUNNING';
    assert.equal(f.controls.canPause.value, true);
    f.current.value.source = 'SCHEDULED';
    assert.equal(f.controls.canPause.value, false,
      '定时任务会话由调度器独占推进、后端直接拒绝交互式暂停，前端同口径不给入口');
    f.current.value.source = 'USER';
    f.current.value.runStatus = 'SUSPENDED';
    assert.equal(f.controls.canPause.value, false, '已挂起就没有可暂停的执行');
  } finally {
    f.scope.stop();
  }
});

test('暂停不改写运行态：等待窗口内禁用，权威状态离开 RUNNING 才放行，失败仍可重试', async t => {
  const suspend = t.mock.method(AgentAPI, 'suspend', async () => undefined);
  const f = fixture();
  t.after(() => f.scope.stop());
  f.current.value.runStatus = 'RUNNING';

  assert.equal(await f.controls.pause(), true);
  assert.equal(suspend.mock.callCount(), 1);
  assert.equal(f.current.value.runStatus, 'RUNNING',
    '不得乐观改写成 SUSPENDED：框架要到下一个检查点才真的停');
  assert.equal(f.controls.isPausing.value, true,
    '等待窗口内保持禁用，才能避免同一圆心变成「继续」时被连点误触');
  assert.equal(await f.controls.pause(), false);
  assert.equal(suspend.mock.callCount(), 1, '等待窗口内不重复发暂停请求');
  assert.ok(f.reconciled.includes('500'), '受理后回读权威状态');

  f.current.value.runStatus = 'SUSPENDED';
  await nextTick();
  assert.equal(f.controls.isPausing.value, false, '权威状态离开 RUNNING 后才解除等待标记');

  f.current.value.runStatus = 'RUNNING';
  assert.equal(await f.controls.pause(), true);
  // 切到同为 IDLE 的其他会话，期间原会话后台结束变 IDLE；切回原会话时 runStatus 未变（IDLE→IDLE），也必须清掉旧等待标记。
  const originalSession = f.current.value;
  f.current.value = { ...session(), id: '600', runStatus: 'IDLE' };
  await nextTick();
  originalSession.runStatus = 'IDLE';
  f.current.value = originalSession;
  await nextTick();
  originalSession.runStatus = 'RUNNING';
  await nextTick();
  assert.equal(f.controls.isPausing.value, false, '切会话期间后台已结束，切回后新一轮不能残留上次的暂停等待标记');

  suspend.mock.mockImplementation(async () => { throw new Error('不能暂停'); });
  assert.equal(await f.controls.pause(), false);
  assert.equal(f.controls.isPausing.value, false, '失败必须放行，否则用户没有重试入口');
  assert.equal(takeToast(), '不能暂停');
});

test('历史重发表单带服务端消息 ID 与附件编辑结果，不回传图片字节', async t => {
  const fetch = t.mock.method(globalThis, 'fetch', async () => Response.json({ code: 1, data: receipt() }));
  const file = new File([new Uint8Array([1, 2])], 'spec.md', { type: 'text/markdown' });
  await AgentAPI.resendCommand({ input: '改写问题', messageId: original.serverMessageId!, sessionId: '500',
    keepAttachmentIds: ['attachment-1'], attachments: [file] });
  assert.match(String(fetch.mock.calls[0]!.arguments[0]), /\/a\/completion\/resend$/);
  const body = fetch.mock.calls[0]!.arguments[1]!.body as FormData;
  assert.equal(body.get('messageId'), '9007199254740993');
  assert.equal(body.get('modelId'), null, '重发不带模型：本轮选型只由服务端记录决定');
  assert.deepEqual(body.getAll('keepAttachmentIds'), ['attachment-1'], '保留的原附件按会话附件标识下发');
  assert.equal(body.getAll('attachment').length, 1, '新增附件走同一个文件字段，类别由服务端判定');
  assert.equal((body.getAll('attachment')[0] as File).name, 'spec.md');
  // 图片不再随请求回传字节：历史缺陷是 Data URL 被表单绑定按逗号切碎。
  assert.deepEqual(body.getAll('imageUrl'), []);
  assert.deepEqual(body.getAll('image'), []);
});

test('视图补入真实消息 ID，更新已有乐观气泡而不把展示 ID 当服务端 ID', () => {
  const messages: ChatMessage[] = [{ id: 'local-display', role: 'user', content: '原问题', turnId: '101', timestamp: 1 }];
  const view: TurnViewVO = { sessionId: '500', turnId: '101', status: 'COMPLETED', viewVersion: '1',
    userMessage: '原问题', userMessageId: original.serverMessageId, blocks: [] };
  upsertTurnViewIntoMessages(messages, view);
  assert.equal(messages[0]!.id, 'local-display');
  assert.equal(messages[0]!.serverMessageId, '9007199254740993');
});

test('实时快照给已有用户气泡补齐真实消息 ID，首个回答到达时也不重复用户气泡', () => {
  for (const hasAnswer of [false, true]) {
    const current = session();
    current.messages = [{ ...original, serverMessageId: undefined }];
    if (hasAnswer) current.messages.push({ id: 'answer', role: 'assistant', turnId: '101', content: '', timestamp: 2 });
    const router = new StreamSessionRouter();
    router.bindRootSession(current);
    const user = current.messages[0]!;
    const snapshot: AgentEvent = { type: 'TURN_SNAPSHOT', timestamp: '', executionId: '901', sessionId: '500',
      turnId: '101', viewVersion: '2', view: { sessionId: '500', turnId: '101', viewVersion: '2', status: 'COMPLETED',
        userMessage: '原问题', userMessageId: original.serverMessageId, blocks: [] } };
    router.dispatch(snapshot);
    assert.equal(user.serverMessageId, original.serverMessageId);
    assert.deepEqual(current.messages.filter(message => message.role === 'user'), [user]);
    router.dispatch({ ...snapshot, viewVersion: '1', view: { ...snapshot.view, viewVersion: '1', userMessageId: '1' } });
    assert.equal(user.serverMessageId, original.serverMessageId);
    router.dispose();
  }
});

test('恢复等待权威事件，不伪造执行状态，恢复前先等订阅就绪', async t => {
  const resume = t.mock.method(AgentAPI, 'resume', async () => ({ code: 1, data: '不是消息正文' }));
  const f = fixture(); t.after(() => f.scope.stop());
  f.current.value.runStatus = 'SUSPENDED';
  f.setReady(async () => false);
  await f.controls.resume();
  assert.equal(resume.mock.calls.length, 0);
  f.setReady(async () => true);
  await f.controls.resume();
  assert.equal(resume.mock.calls.length, 1);
  assert.equal(f.current.value.runStatus, 'SUSPENDED');
  assert.equal(f.current.value.messages[1]!.content, '旧回答');
});

test('补充并恢复传递原轮次与重试身份，失败保留输入，成功后受理', async t => {
  const resume = t.mock.method(AgentAPI, 'resume', async () => ({ code: 0, errMsg: '模拟网络失败' }));
  const f = fixture(); t.after(() => f.scope.stop());
  f.current.value.runStatus = 'SUSPENDED';
  assert.equal(await f.controls.resume('  先别提交  '), false, '受理失败不得报成功，输入区据此保留正文');
  const first = resume.mock.calls[0]!.arguments[1]!;
  assert.equal(first.turnId, '102');
  assert.equal(first.input, '先别提交');
  assert.match(first.requestId, /^[a-f0-9-]{36}$/);
  assert.equal(f.current.value.messages.length, 3, '受理之前不能伪造用户消息');
  resume.mock.mockImplementation(async () => ({ code: 1, data: '9007199254740999' }));
  assert.equal(await f.controls.resume('  先别提交  '), true);
  assert.deepEqual(resume.mock.calls[1]!.arguments[1], first, '失败重试沿用同一请求身份');
  assert.equal(f.current.value.runStatus, 'SUSPENDED', '执行状态等权威事件更新');
  assert.equal(f.controls.paused.value, true, '权威事件到达前仍是挂起态，恢复动作不能提前收起');
});

test('空白补充保持原恢复请求，非空补充以 JSON 发送且雪花 ID 不转数字', async t => {
  const post = t.mock.method(http, 'post', async () => ({ code: 1, data: 'ok' }));
  const payload = { turnId: '9007199254740993', requestId: 'd58322cb-4ef9-4f32-a4cf-1e10bb51b937', input: '补充边界条件' };
  await AgentAPI.resume('500', payload);
  assert.deepEqual(post.mock.calls[0]!.arguments[1], payload);
  const f = fixture(); t.after(() => f.scope.stop());
  f.current.value.runStatus = 'SUSPENDED';
  await f.controls.resume('  ');
  assert.equal(post.mock.calls[1]!.arguments[1], undefined);
});

test('自动恢复发生在订阅等待期间时不向已运行会话提交补充', async t => {
  const resume = t.mock.method(AgentAPI, 'resume', async () => ({ code: 1, data: '' }));
  const f = fixture(); t.after(() => f.scope.stop());
  f.current.value.runStatus = 'SUSPENDED';
  let release!: () => void;
  f.setReady(() => new Promise<boolean>(resolve => { release = () => resolve(true); }));
  const pending = f.controls.resume('验收时检查边界');
  f.current.value.runStatus = 'RUNNING';
  release();
  assert.equal(await pending, false, '补充没被提交，调用方不能据此清掉输入');
  assert.equal(resume.mock.calls.length, 0);
  assert.ok(takeToast());
});

test('订阅等待期间切换会话不把旧会话的补充发出去', async t => {
  const resume = t.mock.method(AgentAPI, 'resume', async () => ({ code: 1, data: '' }));
  const f = fixture(); t.after(() => f.scope.stop());
  f.current.value.runStatus = 'SUSPENDED';
  let release!: () => void;
  f.setReady(() => new Promise<boolean>(resolve => { release = () => resolve(true); }));
  const pending = f.controls.resume('A 的补充');
  f.current.value = { ...session(), id: '600', runStatus: 'SUSPENDED' };
  await nextTick();
  release();
  assert.equal(await pending, false);
  assert.equal(resume.mock.calls.length, 0, '正文只属于发起时那个会话，切走就不落到任何会话上');
});

test('恢复在途不能重复提交，轮次变化后补充换新的请求身份', async t => {
  let release!: () => void;
  const resume = t.mock.method(AgentAPI, 'resume', () => new Promise<{ code: number; data: string }>(resolve => {
    release = () => resolve({ code: 1, data: '' });
  }));
  const f = fixture(); t.after(() => f.scope.stop());
  f.current.value.runStatus = 'SUSPENDED';
  const first = f.controls.resume('旧轮次补充');
  await nextTick();
  assert.equal(await f.controls.resume('旧轮次补充'), false, '在途期间再点一次不产生第二个请求');
  assert.equal(resume.mock.calls.length, 1);
  release(); await first;
  f.current.value.messages.push({ id: 'new', role: 'assistant', turnId: '103', content: '', timestamp: 4 });
  const second = f.controls.resume('旧轮次补充');
  await nextTick();
  release(); await second;
  assert.equal(resume.mock.calls.length, 2);
  const payload = resume.mock.calls[1]!.arguments[1]!;
  assert.equal(payload.turnId, '103');
  assert.notEqual(payload.requestId, resume.mock.calls[0]!.arguments[1]!.requestId, '轮次一变不能沿用旧请求身份');
});

test('补充历史与实时使用服务端消息身份去重，原提问与轮次保持不变', () => {
  const view: TurnViewVO = { sessionId: '500', turnId: '101', status: 'WAITING', viewVersion: '2',
    userMessage: '原提问', userMessageId: '9007199254740993', blocks: [],
    resumeSupplements: [{ messageId: '9007199254740995', text: '先别提交', createdAt: '2026-10-29T01:00:00Z' },
      { messageId: '9007199254740997', text: '检查边界条件' }] };
  const messages: ChatMessage[] = [];
  upsertTurnViewIntoMessages(messages, view);
  assert.deepEqual(messages.map(message => message.content), ['原提问', '先别提交', '检查边界条件', ''],
    '首次历史加载就要显示补充，不能靠第二帧补齐');
  upsertTurnViewIntoMessages(messages, view);
  assert.deepEqual(messages.map(message => message.content), ['原提问', '先别提交', '检查边界条件', '']);
  assert.equal(messages[0]!.serverMessageId, '9007199254740993');
  assert.equal(messages[1]!.serverMessageId, '9007199254740995');
  assert.equal(messages[1]!.isResumeSupplement, true);
  assert.equal(messages[2]!.isResumeSupplement, true);
  assert.equal(messages.filter(message => message.role === 'assistant').length, 1);
  assert.ok(messages.every(message => message.turnId === '101'));
  upsertTurnViewIntoMessages(messages, { ...view, viewVersion: '1', resumeSupplements: [{ messageId: '1', text: '迟到旧帧' }] });
  assert.equal(messages.length, 4);
});

test('补充消息不能按原提问重发，补充锚定发起时的最新一轮', async t => {
  const resume = t.mock.method(AgentAPI, 'resume', async () => ({ code: 1, data: 'accepted' }));
  const f = fixture(); t.after(() => f.scope.stop());
  f.controls.edit({ ...original, isResumeSupplement: true });
  assert.equal(f.controls.editTarget.value, null);
  f.current.value.runStatus = 'SUSPENDED';
  f.current.value.messages.push({ id: 'next', role: 'assistant', content: '', timestamp: 4, turnId: '103' });
  await f.controls.resume('新轮次的补充');
  assert.equal(resume.mock.calls[0]!.arguments[1]!.turnId, '103');
});

test('未决卡片禁止普通恢复，必须走原卡片决策链路', async t => {
  const resume = t.mock.method(AgentAPI, 'resume', async () => ({ code: 1, data: '' }));
  const f = fixture(); t.after(() => f.scope.stop());
  f.current.value.runStatus = 'SUSPENDED';
  f.current.value.messages[1]!.promptCards = [{ id: 'choice', type: 'PROMISE', status: 'pending' } as ToolCallVO];
  assert.equal(f.controls.canResume.value, false);
  await f.controls.resume();
  assert.equal(resume.mock.calls.length, 0);
});

test('未决卡片上浮到输入区上方 Dock，恢复动作由输入区按钮承担', () => {
  // 装配级断言：这两处接线没有便宜的渲染入口（ChatView 依赖整棵会话树），
  // 但拿掉任何一处，用户就会在「卡片已经占住输入位」时又看到一排禁用按钮。金丝雀：正则确实命中两处。
  //
  // 设计变更（4b939ab5）：非计划类未决卡片不再靠隐藏输入区「让位」，而是上浮到输入区上方的
  // PendingInteractionDock；输入区保持可见，用户仍可补充说明，已敲了一半的草稿也不会因为
  // 切走再切回而被 v-show 抢走焦点。所以这里断言的是 Dock 接线，而不是旧的 v-show。
  const view = fs.readFileSync(path.join(HERE, '../src/views/chat/ChatView.vue'), 'utf8');
  assert.match(view, /<PendingInteractionDock[\s\S]{0,400}dockedPendingInteractions/,
    '未决卡片必须由输入区上方的 Dock 承载，否则用户看不到真正的下一步动作');
  assert.doesNotMatch(view, /v-show="!executionControls\.hasUnresolved\.value"/,
    '输入区不能再整块隐藏：草稿与焦点都留在原处，卡片由 Dock 呈现');

  assert.doesNotMatch(view, /ChatExecutionControls/,
    '暂停提示条已删除：恢复入口挂在输入区发送按钮的 hover 动作条上');
  assert.match(view, /:pausedActions="pausedActions"/,
    '输入区必须拿到暂停动作，否则挂起态就没有任何恢复入口');
});

test('取消编辑不调用接口，缺少真实消息 ID 时不提供历史重发', async t => {
  const resend = t.mock.method(AgentAPI, 'resendCommand', async () => ({ code: 1, data: receipt() }));
  const f = fixture(); t.after(() => f.scope.stop());
  f.controls.edit({ ...original, serverMessageId: undefined });
  assert.equal(f.controls.editTarget.value, null);
  f.controls.edit({ ...original, unsent: true });
  assert.equal(f.controls.editTarget.value, null);
  f.controls.edit(f.current.value.messages[0]!);
  f.controls.draft.value = '改写';
  f.controls.cancelEdit();
  await f.controls.resend();
  assert.equal(resend.mock.calls.length, 0);
  assert.equal(f.current.value.messages[0]!.content, '原问题');
});

test('受理成功后才按回执作废原轮次及后续轮次，保留已经到达的新轮次', async t => {
  const resend = t.mock.method(AgentAPI, 'resendCommand', async () => ({ code: 1, data: receipt() }));
  const f = fixture(); t.after(() => f.scope.stop());
  f.current.value.messages.push({ id: 'new-answer', role: 'assistant', turnId: '103', content: '新的输出', timestamp: 4 });
  f.controls.edit(f.current.value.messages[0]!);
  f.controls.draft.value = '改写后的问题';
  await f.controls.resend();
  const command = resend.mock.calls[0]!.arguments[0];
  assert.equal(command.messageId, original.serverMessageId);
  assert.equal(command.input, '改写后的问题');
  // 附件默认不动：字段缺省即表示原附件全保留（空数组才是全删）。
  assert.equal(command.keepAttachmentIds, undefined);
  assert.deepEqual(command.attachments, []);
  assert.deepEqual(f.current.value.messages.map(message => message.turnId), ['103']);
  assert.equal(f.current.value.historyRevision, '2');
  assert.equal(f.controls.editTarget.value, null);
  assert.equal(f.current.value.messages.some(message => message.turnId === '101'), false);
});

test('重发提交附件编辑结果：移掉的附件不进保留列表，新选的文件随表单上传', async t => {
  const resend = t.mock.method(AgentAPI, 'resendCommand', async () => ({ code: 1, data: receipt() }));
  const f = fixture(); t.after(() => f.scope.stop());
  f.controls.edit(f.current.value.messages[0]!);
  f.controls.draft.value = '改写后的问题';
  const file = new File([new Uint8Array([7])], 'new.png', { type: 'image/png' });
  await f.controls.resend({ keepAttachmentIds: [], attachments: [file] });
  const command = resend.mock.calls[0]!.arguments[0];
  assert.deepEqual(command.keepAttachmentIds, [], '空列表＝原附件全部移除');
  assert.deepEqual(command.attachments, [file]);
});

test('删光附件且正文为空的重发被拦下，不发出去', async t => {
  const resend = t.mock.method(AgentAPI, 'resendCommand', async () => ({ code: 1, data: receipt() }));
  const f = fixture(); t.after(() => f.scope.stop());
  f.controls.edit(f.current.value.messages[0]!);
  f.controls.draft.value = '   ';
  await f.controls.resend({ keepAttachmentIds: [], attachments: [] });
  assert.equal(resend.mock.calls.length, 0);
  assert.equal(takeToast(), '修改后的提问不能为空');
});

test('旧格式提问的图片没有附件标识，编辑入口直接说明不能重发', t => {
  const f = fixture(); t.after(() => f.scope.stop());
  f.controls.edit({ ...original, attachments: [], imageUrls: ['data:image/png;base64,cHJvYmU='] });
  assert.equal(f.controls.editTarget.value, null);
  assert.match(takeToast() ?? '', /旧格式/);
});

test('重发失败保留原对话和编辑稿，不乐观删除历史', async t => {
  t.mock.method(AgentAPI, 'resendCommand', async () => ({ code: 0, errMsg: '执行登记失败' }));
  const f = fixture(); t.after(() => f.scope.stop());
  f.controls.edit(f.current.value.messages[0]!);
  f.controls.draft.value = '仍需保留的编辑稿';
  await f.controls.resend();
  assert.equal(f.current.value.messages.length, 3);
  assert.equal(f.controls.draft.value, '仍需保留的编辑稿');
  assert.ok(f.controls.editTarget.value);
  assert.equal(takeToast(), '执行登记失败');
});

test('在途重发禁止重复提交，等待订阅期间切换会话不提交旧编辑', async t => {
  let finish!: (value: boolean) => void;
  const gate = new Promise<boolean>(resolve => { finish = resolve; });
  const resend = t.mock.method(AgentAPI, 'resendCommand', async () => ({ code: 1, data: receipt() }));
  const f = fixture(); t.after(() => f.scope.stop());
  f.setReady(async () => gate);
  f.controls.edit(f.current.value.messages[0]!);
  const pending = f.controls.resend();
  await f.controls.resend();
  f.current.value = { ...session(), id: '600' };
  await nextTick();
  finish(true);
  await pending;
  assert.equal(resend.mock.calls.length, 0);
  assert.equal(f.controls.editTarget.value, null);
});

test('作废轮次的迟到块与生命周期帧不能恢复旧气泡，合法新轮次仍可显示', () => {
  const current = session();
  applyResendAcceptance(current, receipt());
  const router = new StreamSessionRouter();
  router.bindRootSession(current);
  const snapshot = (turnId: string): AgentEvent => ({ type: 'TURN_SNAPSHOT', timestamp: '', executionId: '901',
    sessionId: '500', turnId, viewVersion: '1', view: { sessionId: '500', turnId, viewVersion: '1',
      status: 'COMPLETED', userMessage: '旧帧或新帧', blocks: [] } });
  router.dispatch(snapshot('101'));
  assert.deepEqual(current.messages, []);
  assert.equal(acceptsChatEvent(current, { type: 'EXECUTION_COMPLETED', timestamp: '', executionId: '901',
    metaData: { sessionId: '500', turnId: '101' } }), false);
  router.dispatch(snapshot('103'));
  assert.ok(current.messages.some(message => message.turnId === '103'));
  router.dispose();
});

test('缺少作废范围的回执不能被前端猜测补齐', () => {
  const current = session();
  assert.throws(() => applyResendAcceptance(current, { sessionId: '500', turnId: '103' }));
  assert.equal(current.messages.length, 3);
});

test('重发期间历史翻页已返回但还在等待动画，旧页不能补回作废轮次', async t => {
  setActivePinia(createPinia());
  const current = ref(session());
  current.value.hasMoreMessages = true;
  current.value.nextMessageCursor = '100';
  t.mock.method(chatApi, 'fetchSessionMessages', async () => ({ ok: true as const, data: {
    promptCards: [], turns: {}, turnViews: { '101': { sessionId: '500', turnId: '101', status: 'COMPLETED',
      viewVersion: '3', userMessage: '已经作废的旧问题', blocks: [] } }, hasMore: false, nextCursor: null,
  } }));
  let release!: () => void;
  let notifyScheduled!: () => void;
  const scheduled = new Promise<void>(resolve => { notifyScheduled = resolve; });
  const history = useChatHistory({ currentActiveSession: computed(() => current.value), localSessions: ref([current.value]),
    messagesContainerRef: ref(null), scheduleTimeout: handler => { release = handler; notifyScheduled(); return 0; } });
  const pending = history.handleLoadMoreHistory();
  await scheduled;
  applyResendAcceptance(current.value, receipt());
  release();
  await pending;
  assert.deepEqual(current.value.messages, []);
  assert.equal(current.value.turnViews?.['101'], undefined);
});
