import test from 'node:test';
import assert from 'node:assert/strict';
import {computed, nextTick, ref} from 'vue';
import {
  classifyLocalFile,
  composeMentionPathBlocks,
  isFileMentionTrigger,
  isSupportedMentionImage,
  resolveFileMentionQuery,
  stripFileMentionTrigger,
} from '../src/utils/fileMention';
import {useChatFileMentions} from '../src/composables/useChatFileMentions';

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

test('isSupportedMentionImage / classifyLocalFile 与 composeMentionPathBlocks 格式校验', () => {
  assert.equal(isSupportedMentionImage('assets/a.PNG'), true);
  assert.equal(isSupportedMentionImage('assets/a.webp'), true);
  assert.equal(isSupportedMentionImage('src/main.ts'), false);
  assert.equal(isSupportedMentionImage('assets/icon.svg'), false);
  // 上传入口的唯一分流判据：图片扩展名之外一律按文本引用
  assert.equal(classifyLocalFile('截图.PNG'), 'image');
  assert.equal(classifyLocalFile('运行日志.log'), 'file');
  assert.equal(classifyLocalFile('没有扩展名'), 'file');

  const block = composeMentionPathBlocks([
    { displayPath: 'logs/big.log', absolutePath: 'D:\\repo\\logs\\big.log', size: 120_000 },
  ]);
  assert.match(block, /\[文件引用: logs\/big\.log\]/);
  assert.match(block, /绝对路径: D:\\repo\\logs\\big\.log/);
});

test('addLocalFiles：按扩展名分流，文本按绝对路径进引用列表、图片原样退回草稿上传', async t => {
  const prevWindow = (globalThis as { window?: unknown }).window;
  const asked: string[] = [];
  const mountWindow = (withPathForFile: boolean) => {
    (globalThis as { window: unknown }).window = {
      location: { origin: 'http://localhost:8088' },
      localStorage: { getItem: () => null },
      electronAPI: withPathForFile
        ? {
          pathForFile: (file: File) => {
            asked.push(file.name);
            return `D:\\downloads\\${file.name}`;
          },
        }
        : {},
    };
  };
  mountWindow(true);
  t.after(() => {
    if (prevWindow === undefined) delete (globalThis as { window?: unknown }).window;
    else (globalThis as { window?: unknown }).window = prevWindow;
  });

  const mention = useChatFileMentions({
    sessionId: () => '1',
    workspaceId: () => '7',
    maxInputChars: ref(500),
    maxImages: ref(5),
    canAttachImages: computed(() => true),
    currentImageCount: () => 0,
    uploadDraftImage: async file => ({id: 'img-1', name: file.name}),
  });

  const images = mention.addLocalFiles([
    new File(['x'], 'shot.PNG', {type: 'image/png'}),
    new File(['log'], 'run.log', {type: 'text/plain'}),
  ]);
  assert.equal(images.length, 1, '图片要交回调用方走草稿上传');
  assert.equal(images[0]?.name, 'shot.PNG');
  assert.deepEqual(mention.mentionedFiles.value,
    [{path: 'D:\\downloads\\run.log', name: 'run.log', kind: 'file'}], '文本文件按绝对路径进引用列表');
  assert.deepEqual(asked, ['run.log'], '走图片链路的文件不该白问一次路径');

  // 浏览器端没有 pathForFile：文本文件明确报桌面端限制，而不是静默丢掉用户选的文件。
  mountWindow(false);
  assert.deepEqual(mention.addLocalFiles([new File(['a'], 'notes.md')]), []);
  assert.match(mention.resolveError.value, /桌面端/);
  // 但图片不需要路径，浏览器端照旧走草稿上传。
  assert.equal(mention.addLocalFiles([new File(['p'], 'pic.png')]).length, 1);
});

test('useChatFileMentions：发送时内联 <=100KB、大文件附绝对路径、图片走草稿上传，且超限零上传拒绝', async t => {
  const prevWindow = (globalThis as { window?: unknown }).window;
  const uploadedFiles: File[] = [];
  const searchCalls: Array<{ workspaceId?: string; baseUrl: string; keyword: string }> = [];
  let readImageCalls = 0;

  (globalThis as { window: unknown }).window = {
    location: { origin: 'http://localhost:8088' },
    localStorage: { getItem: () => null },
    electronAPI: {
      searchPreviewFiles: async (req: { workspaceId?: string; baseUrl: string; keyword: string }) => {
        searchCalls.push(req);
        return {
          ok: true,
          data: { results: [{ name: 'small.ts', path: 'src/small.ts', dir: false }], truncated: false, partial: false },
        };
      },
      readMentionFile: async ({ path }: { path: string }) => {
        if (path === 'src/small.ts') {
          return { ok: true, data: { mode: 'inline', path: 'D:\\repo\\src\\small.ts', content: 'const a = 1;', encoding: 'UTF-8', size: 12 } };
        }
        return { ok: true, data: { mode: 'path', path: 'D:\\repo\\logs\\big.log', size: 200_000 } };
      },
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
  const maxInputChars = ref(500);
  const maxImages = ref(5);
  const canAttachImages = computed(() => true);

  const mention = useChatFileMentions({
    sessionId: () => sessionId.value,
    workspaceId: () => workspaceId.value,
    maxInputChars,
    maxImages,
    canAttachImages,
    currentImageCount: () => 0,
    uploadDraftImage: async file => {
      uploadedFiles.push(file);
      return { id: 'img-1', name: file.name };
    },
  });

  // 刚敲 @（空关键词）时不扫工作区；输入文件名后按目录树口径触发搜索。
  mention.open(0);
  assert.equal(searchCalls.length, 0);
  mention.syncWithInput('@sma', 4);
  await new Promise(resolve => setTimeout(resolve, 300));
  assert.equal(searchCalls.length, 1);
  assert.deepEqual(searchCalls[0], {
    sessionId: undefined,
    workspaceId: '7',
    baseUrl: 'http://localhost:8088',
    keyword: 'sma',
  });
  assert.equal(mention.results.value.length, 1);
  mention.close();

  mention.addFile({ name: 'small.ts', path: 'src/small.ts', dir: false });
  mention.addFile({ name: 'big.log', path: 'logs/big.log', dir: false });
  mention.addFile({ name: 'shot.png', path: 'shot.png', dir: false });

  // 从无会话到首次创建会话（null -> '101'），同一工作区下不应丢失已选文件。
  sessionId.value = '101';
  await nextTick();
  assert.equal(mention.mentionedFiles.value.length, 3);

  const okRes = await mention.resolveForSend('请看 @small.ts @big.log @shot.png', []);
  assert.equal(okRes.ok, true);
  if (okRes.ok) {
    assert.match(okRes.combinedText, /\[文档: src\/small\.ts\]/);
    assert.match(okRes.combinedText, /const a = 1;/);
    assert.match(okRes.combinedText, /\[文件引用: logs\/big\.log\]/);
    assert.match(okRes.combinedText, /D:\\repo\\logs\\big\.log/);
    assert.deepEqual(okRes.uploadedImages, [{ id: 'img-1', name: 'shot.png' }]);
  }
  assert.equal(uploadedFiles.length, 1);

  // 总字数超限时拒绝，且不得读取/上传图片。
  maxInputChars.value = 30;
  readImageCalls = 0;
  const charRejected = await mention.resolveForSend('请看', []);
  assert.equal(charRejected.ok, false);
  assert.equal(readImageCalls, 0);
  assert.equal(uploadedFiles.length, 1);

  // 图片超限直接拒绝。
  maxInputChars.value = 500;
  maxImages.value = 0;
  const imgRejected = await mention.resolveForSend('请看', []);
  assert.equal(imgRejected.ok, false);
  assert.match(mention.resolveError.value, /最多 0 张/);

  // 切换到不同会话时清空已选文件。
  sessionId.value = '102';
  await nextTick();
  assert.equal(mention.mentionedFiles.value.length, 0);
});
