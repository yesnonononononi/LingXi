import test from 'node:test';
import assert from 'node:assert/strict';
import {AgentAPI} from '../src/services/agent';
import {useChatImageAttachments} from '../src/composables/useChatImageAttachments';
import {upsertTurnViewIntoMessages} from '../src/views/chat/blockProjection';
import {TurnStreamReducer} from '../src/views/chat/turnStreamReducer';
import type {ChatMessage} from '../src/types/chat';
import type {TurnViewVO} from '../src/types/block';
import {useToast} from '../src/composables/useToast';

function takeToast(): string | undefined {
  const {toasts, dismiss} = useToast();
  const message = toasts.value[toasts.value.length - 1]?.message;
  for (const item of [...toasts.value]) dismiss(item.id);
  return message;
}

test.beforeEach(() => takeToast());

const image = (name: string) => new File([name], name, { type: 'image/png' });

/** 附件只存草稿图片引用：上传成功才进列表，这里给一个总成功的上传桩。 */
const draftUploader = (sink: string[] = []) => async (file: File) => {
  sink.push(file.name);
  return {id: `img-${file.name}`, name: file.name};
};

test('数量来自接口：累加选择、超限整批拒绝，删除和清空释放预览', async (t) => {
  t.mock.method(AgentAPI, 'chatLimits', async () => ({ code: 1, data: { maxImages: 3 } }));
  const create = t.mock.method(URL, 'createObjectURL', file => `blob:${(file as File).name}`);
  const revoke = t.mock.method(URL, 'revokeObjectURL', () => {});
  const uploaded: string[] = [];
  const state = useChatImageAttachments({uploadImage: draftUploader(uploaded)});
  await state.addImages([image('blocked.png')]);
  assert.equal(state.attachments.value.length, 0);
  await state.loadLimits();
  await state.addImages([image('a.png'), image('b.png')]);
  await state.addImages([image('c.png')]);
  assert.equal(state.attachments.value.length, 3);
  assert.deepEqual(uploaded, ['a.png', 'b.png', 'c.png'], '每张图选中即上传，顺序与选择一致');
  await state.addImages([image('d.png')]);
  assert.match(takeToast() ?? '', /最多上传 3 张/);
  assert.equal(state.attachments.value.length, 3);
  assert.equal(create.mock.callCount(), 3);
  state.removeImage(1);
  assert.equal(revoke.mock.calls[0]?.arguments[0], 'blob:b.png');
  assert.deepEqual(state.attachments.value.map(item => item.id), ['img-a.png', 'img-c.png']);
  state.clearImages();
  assert.equal(revoke.mock.callCount(), 3);
});

test('上传失败的图不进列表：只提示，不留下没有 id 的幽灵附件', async (t) => {
  t.mock.method(AgentAPI, 'chatLimits', async () => ({ code: 1, data: { maxImages: 3 } }));
  const revoke = t.mock.method(URL, 'revokeObjectURL', () => {});
  const state = useChatImageAttachments({
    uploadImage: async (file: File) => (file.name === 'bad.png' ? null : {id: `img-${file.name}`, name: file.name}),
  });
  await state.loadLimits();
  const results = await state.addImages([image('bad.png'), image('ok.png')]);
  assert.deepEqual(results.map(item => (item ? item.id : null)), [null, 'img-ok.png'],
    '结果必须与入参位置对齐（队列编辑要按位置配对）');
  assert.deepEqual(state.attachments.value.map(item => item.id), ['img-ok.png']);
  assert.match(takeToast() ?? '', /上传/);
  assert.equal(revoke.mock.callCount(), 1, '失败图的本地预览必须立即释放');
});

test('限制加载失败不能自行猜上限，重试后采用新值', async (t) => {
  let request = 0;
  t.mock.method(AgentAPI, 'chatLimits', async () => {
    if (request++ === 0) throw new Error('网络断开');
    return { code: 1, data: { maxImages: 2 } };
  });
  const state = useChatImageAttachments();
  await state.loadLimits();
  assert.equal(state.maxImages.value, null);
  assert.equal(state.canAttach.value, false);
  assert.equal(state.limitsError.value, '网络断开');
  await state.loadLimits();
  assert.equal(state.maxImages.value, 2);
  assert.equal(state.canAttach.value, true);
});

test('实际发送 API 只带草稿图片 id，不重传字节', async (t) => {
  let body: FormData | undefined;
  t.mock.method(globalThis, 'fetch', async (_url, options) => {
    body = options?.body as FormData;
    return Response.json({ code: 1, data: { sessionId: '42', turnId: '43' } });
  });
  await AgentAPI.acceptCommand({ input: '比较图片', sessionId: '42', modelId: 1, workspaceId: 1,
    agentId: 1, workDir: '', mode: 'AUTO', draftImageIds: ['11', '12'],
    imageUrl: ['https://example.com/a.png', 'https://example.com/b.png'] });
  assert.deepEqual(body!.getAll('draftImageIds'), ['11', '12'],
    '图片已在会话草稿里，发送只带 id 且顺序不乱');
  assert.equal(body!.getAll('image').length, 0, '不得再把图片字节重新上传一遍');
  assert.deepEqual(body!.getAll('imageUrl'), ['https://example.com/a.png', 'https://example.com/b.png']);
});

test('实时提问与刷新历史保留所有图片，权威历史替换预览且不重复建气泡', () => {
  const messages: ChatMessage[] = [];
  const reducer = new TurnStreamReducer(messages, { sessionId: '42' });
  reducer.pushUserMessage('比较图片', ['data:image/png;base64,YQ==', 'data:image/png;base64,Yg==']);
  reducer.bindUserMessageTurn('43');
  assert.equal(messages[0]?.imageUrls?.length, 2);
  const history: TurnViewVO = { sessionId: '42', turnId: '43', status: 'COMPLETED', viewVersion: 1,
    userMessage: '比较图片', userImageUrls: ['https://example.com/a.png', 'https://example.com/b.png'], blocks: [] };
  upsertTurnViewIntoMessages(messages, history);
  assert.equal(messages.filter(message => message.role === 'user').length, 1);
  assert.deepEqual(messages[0]?.imageUrls, history.userImageUrls);
  const reloaded: ChatMessage[] = [];
  upsertTurnViewIntoMessages(reloaded, history);
  assert.deepEqual(reloaded.find(message => message.role === 'user')?.imageUrls, history.userImageUrls);
});

test('只有图片的失败轮次仍能还原用户提问', () => {
  const messages: ChatMessage[] = [];
  upsertTurnViewIntoMessages(messages, { sessionId: '42', turnId: '43', status: 'FAILED', viewVersion: 1,
    userImageUrls: ['https://example.com/a.png', 'https://example.com/b.png'], blocks: [] });
  assert.deepEqual(messages[0]?.imageUrls, ['https://example.com/a.png', 'https://example.com/b.png']);
});
