import test from 'node:test';
import assert from 'node:assert/strict';
import {computed, nextTick, ref} from 'vue';
import {
  classifyLocalFile,
  isFileMentionTrigger,
  isSupportedMentionDocument,
  isSupportedMentionImage,
  resolveFileMentionQuery,
  stripFileMentionTrigger,
} from '../src/utils/fileMention';
import {useChatFileMentions} from '../src/composables/useChatFileMentions';
import {useToast} from '../src/composables/useToast';
import {registerWindowFileDropTarget} from '../src/components/chat/windowFileDrop';

function takeToast(): string | undefined {
  const {toasts, dismiss} = useToast();
  const message = toasts.value[toasts.value.length - 1]?.message;
  for (const item of [...toasts.value]) dismiss(item.id);
  return message;
}

test.beforeEach(() => takeToast());

test('isFileMentionTrigger：支持行首、空格与中文后敲 @，排除邮箱与粘贴/组合态', () => {
  assert.equal(isFileMentionTrigger({ data: '@' }, '@', 0), true);
  assert.equal(isFileMentionTrigger({ data: '@' }, '请看 @', 3), true);
  assert.equal(isFileMentionTrigger({ data: '@' }, '请看@', 2), true);
  assert.equal(isFileMentionTrigger({ data: '@' }, 'user@', 4), false);
  assert.equal(isFileMentionTrigger({ data: '@', inputType: 'insertFromPaste' }, '@', 0), false);
  assert.equal(isFileMentionTrigger({ data: '@', isComposing: true }, '@', 0), false);
});

test('resolveFileMentionQuery 与 stripFileMentionTrigger：选中后移除 @关键词，不留多余空格', () => {
  assert.equal(resolveFileMentionQuery('看看 @App', 3, 7), 'App');
  assert.equal(resolveFileMentionQuery('看看 @App 正文', 3, 10), null);
  assert.equal(resolveFileMentionQuery('看看 @App', 3, 2), null);

  const mid = stripFileMentionTrigger('请对比 @App 和另一份', 4, 8);
  assert.equal(mid.text, '请对比 和另一份');
  assert.equal(mid.caret, 4);

  const end = stripFileMentionTrigger('@App', 0, 4);
  assert.equal(end.text, '');
  assert.equal(end.caret, 0);
});

test('isSupportedMentionImage / isSupportedMentionDocument / classifyLocalFile 三分类校验', () => {
  assert.equal(isSupportedMentionImage('assets/a.PNG'), true);
  assert.equal(isSupportedMentionImage('assets/a.webp'), true);
  assert.equal(isSupportedMentionImage('src/main.ts'), false);
  assert.equal(isSupportedMentionImage('assets/icon.svg'), false);

  assert.equal(isSupportedMentionDocument('docs/需求.DOCX'), true);
  assert.equal(isSupportedMentionDocument('deck.pptx'), true);
  assert.equal(isSupportedMentionDocument('sheet.xlsx'), true);
  assert.equal(isSupportedMentionDocument('manual.pdf'), true);
  assert.equal(isSupportedMentionDocument('notes.md'), false);

  assert.equal(classifyLocalFile('截图.PNG'), 'image');
  assert.equal(classifyLocalFile('方案.docx'), 'document');
  assert.equal(classifyLocalFile('汇报.pptx'), 'document');
  assert.equal(classifyLocalFile('报表.xlsx'), 'document');
  assert.equal(classifyLocalFile('手册.PDF'), 'document');
  assert.equal(classifyLocalFile('运行日志.log'), 'text');
  assert.equal(classifyLocalFile('没有扩展名'), 'text');
});

test('addLocalFiles：图片退回草稿上传，文档与文本直接保留 File 并支持发送上传（无需暴露绝对路径）', async t => {
  const prevWindow = (globalThis as { window?: unknown }).window;
  (globalThis as { window: unknown }).window = {
    location: { origin: 'http://localhost:8088' },
    localStorage: { getItem: () => null },
    desktopAPI: {
      pathForFile: (file: File) => `D:\\downloads\\${file.name}`,
    },
  };
  t.after(() => {
    if (prevWindow === undefined) delete (globalThis as { window?: unknown }).window;
    else (globalThis as { window?: unknown }).window = prevWindow;
  });

  const uploadedAttachments: File[] = [];
  const mention = useChatFileMentions({
    sessionId: () => '1',
    workspaceId: () => '7',
    maxImages: ref(5),
    canAttachImages: computed(() => true),
    currentImageCount: () => 0,
    uploadDraftImage: async file => ({id: 'img-1', name: file.name}),
    uploadAttachment: async file => {
      uploadedAttachments.push(file);
      return {id: `att-${uploadedAttachments.length}`, name: file.name, size: file.size, mime: file.type, kind: 'document'};
    },
  });

  const docxFile = new File(['docx'], 'spec.docx', {type: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document'});
  const logFile = new File(['log'], 'run.log', {type: 'text/plain'});
  const images = mention.addLocalFiles([
    new File(['x'], 'shot.PNG', {type: 'image/png'}),
    docxFile,
    logFile,
  ]);
  assert.equal(images.length, 1, '图片要交回调用方走草稿上传');
  assert.equal(images[0]?.name, 'shot.PNG');
  assert.equal(mention.mentionedFiles.value.length, 2);
  assert.equal(mention.mentionedFiles.value[0]?.kind, 'document');
  assert.equal(mention.mentionedFiles.value[1]?.kind, 'text');

  const res = await mention.resolveForSend('请汇总', []);
  assert.equal(res.ok, true);
  if (res.ok) {
    assert.equal(res.combinedText, '请汇总');
    assert.equal(res.uploadedAttachments.length, 2);
  }
  assert.deepEqual(uploadedAttachments.map(f => f.name), ['spec.docx', 'run.log']);
});

test('useChatFileMentions：工作区 @ 引用非图片统一经 readWorkspaceAttachment 上传拿 id，图片走草稿上传', async t => {
  const prevWindow = (globalThis as { window?: unknown }).window;
  const uploadedImages: File[] = [];
  const uploadedAttachments: File[] = [];
  const uploadedSourcePaths: Array<string | undefined> = [];
  const searchCalls: Array<{ workspaceId?: string; baseUrl: string; keyword: string }> = [];
  let readImageCalls = 0;

  (globalThis as { window: unknown }).window = {
    location: { origin: 'http://localhost:8088' },
    localStorage: { getItem: () => null },
    desktopAPI: {
      searchPreviewFiles: async (req: { workspaceId?: string; baseUrl: string; keyword: string }) => {
        searchCalls.push(req);
        return {
          ok: true,
          data: { results: [{ name: 'spec.docx', path: 'docs/spec.docx', dir: false }], truncated: false, partial: false },
        };
      },
      readWorkspaceAttachment: async ({ path }: { path: string }) => ({
        ok: true,
        data: {
          path: `D:\\repo\\${path}`,
          name: path.split('/').pop() ?? path,
          size: 4,
          bytes: new Uint8Array([80, 75, 3, 4]),
        },
      }),
      readWorkspaceImage: async () => {
        readImageCalls += 1;
        return {
          ok: true,
          data: {
            path: 'D:\\repo\\shot.png',
            name: 'shot.png',
            mime: 'image/png',
            size: 4,
            bytes: new Uint8Array([137, 80, 78, 71]),
          },
        };
      },
    },
  };
  t.after(() => {
    if (prevWindow === undefined) delete (globalThis as { window?: unknown }).window;
    else (globalThis as { window?: unknown }).window = prevWindow;
  });

  const sessionId = ref<string | null>(null);
  const workspaceId = ref<string | null>('7');
  const maxImages = ref(5);
  const canAttachImages = computed(() => true);

  const mention = useChatFileMentions({
    sessionId: () => sessionId.value,
    workspaceId: () => workspaceId.value,
    maxImages,
    canAttachImages,
    currentImageCount: () => 0,
    uploadDraftImage: async file => {
      uploadedImages.push(file);
      return { id: 'img-1', name: file.name };
    },
    uploadAttachment: async (file, sourcePath) => {
      uploadedAttachments.push(file);
      uploadedSourcePaths.push(sourcePath);
      const id = 'a'.repeat(32);
      return { id, name: file.name, size: file.size, mime: 'application/octet-stream', kind: 'document' };
    },
  });

  mention.open(0);
  assert.equal(searchCalls.length, 0);
  mention.syncWithInput('@spe', 4);
  await new Promise(resolve => setTimeout(resolve, 300));
  assert.equal(searchCalls.length, 1);
  assert.equal(mention.results.value.length, 1);
  mention.close();

  mention.addFile({ name: 'spec.docx', path: 'docs/spec.docx' });
  mention.addFile({ name: 'big.log', path: 'logs/big.log' });
  mention.addFile({ name: 'shot.png', path: 'shot.png' });

  // 从无会话到首次创建会话（null -> '101'），同一工作区下不应丢失已选文件。
  sessionId.value = '101';
  await nextTick();
  assert.equal(mention.mentionedFiles.value.length, 3);

  const okRes = await mention.resolveForSend('请看附件', []);
  assert.equal(okRes.ok, true);
  if (okRes.ok) {
    assert.equal(okRes.combinedText, '请看附件', '非图片附件不在前端内联正文或拼绝对路径');
    assert.equal(okRes.uploadedAttachments.length, 2);
    assert.deepEqual(okRes.uploadedImages, [{ id: 'img-1', name: 'shot.png' }]);
  }
  assert.deepEqual(uploadedAttachments.map(f => f.name), ['spec.docx', 'big.log']);
  assert.deepEqual(uploadedSourcePaths, ['docs/spec.docx', 'logs/big.log'], '工作区相对路径要随附件上传交给模型定位');
  assert.equal(uploadedImages.length, 1);
  assert.equal(readImageCalls, 1);

  // 图片超限直接拒绝。
  maxImages.value = 0;
  const imgRejected = await mention.resolveForSend('请看', []);
  assert.equal(imgRejected.ok, false);
  assert.match(takeToast() ?? '', /最多 0 张/);

  // 切换到不同会话时清空已选文件。
  sessionId.value = '102';
  await nextTick();
  assert.equal(mention.mentionedFiles.value.length, 0);
});

test('窗口文件拖放仲裁：一次拖入只交给一个输入区，最近聚焦者优先，否则最早挂载的那个', t => {
  const prevWindow = (globalThis as {window?: unknown}).window;
  const listeners: Array<(event: {paths: string[]}) => void> = [];
  let disposed = 0;
  (globalThis as {window: unknown}).window = {
    desktopAPI: {
      onFileDrop: (handler: (event: {paths: string[]}) => void) => {
        listeners.push(handler);
        return () => { disposed += 1; };
      },
    },
  };
  t.after(() => {
    if (prevWindow === undefined) delete (globalThis as {window?: unknown}).window;
    else (globalThis as {window?: unknown}).window = prevWindow;
  });

  const drops: string[] = [];
  const main = registerWindowFileDropTarget(paths => drops.push(`main:${paths.join(',')}`));
  const pane = registerWindowFileDropTarget(paths => drops.push(`pane:${paths.join(',')}`));
  t.after(() => {
    main.dispose();
    pane.dispose();
  });

  assert.equal(listeners.length, 1, '整个窗口只挂一个监听：多挂一个就会把同一批文件塞进多个输入框');
  listeners[0]({paths: ['a.txt']});
  assert.deepEqual(drops, ['main:a.txt'], '没有任何输入区获得过焦点时落到最早挂载的主视图');

  pane.markFocused();
  listeners[0]({paths: ['b.txt']});
  assert.deepEqual(drops.at(-1), 'pane:b.txt');

  main.markFocused();
  listeners[0]({paths: ['c.txt']});
  assert.deepEqual(drops.at(-1), 'main:c.txt');

  pane.dispose();
  listeners[0]({paths: ['d.txt']});
  assert.deepEqual(drops.at(-1), 'main:d.txt', '分屏关掉后仍落到主视图');

  main.dispose();
  assert.equal(disposed, 1, '没有接收者后窗口监听一并撤掉，不再往外漏回调');
});
