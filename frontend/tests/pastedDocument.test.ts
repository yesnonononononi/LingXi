import test from 'node:test';
import assert from 'node:assert/strict';
import {createRequire} from 'node:module';
import {h, nextTick} from 'vue';
import {
    composeMessageWithDocuments,
    createPastedDocument,
    formatDocumentStat,
    isLargePastedText,
    LARGE_TEXT_MIN_CHARS,
    LARGE_TEXT_MIN_LINES,
    parseMessageDocuments,
    resolvePastedDocumentTitle,
} from '../src/utils/pastedDocument.js';

const requireCjs = createRequire(import.meta.url);
const harness = requireCjs('./support/chatProcessHarness.cjs') as {
  componentFromSrc: (relative: string, options?: Record<string, unknown>) => unknown;
  mountComponent: (t: unknown, component: unknown, props: Record<string, unknown>) => MemoryNode;
  findAll: (node: MemoryNode, predicate: (node: MemoryNode) => boolean) => MemoryNode[];
  find: (node: MemoryNode, predicate: (node: MemoryNode) => boolean) => MemoryNode | undefined;
  text: (node: MemoryNode) => string;
};

interface MemoryNode {
  tag: string;
  text: string;
  props: Record<string, unknown>;
  listeners: Record<string, Array<(event: unknown) => void>>;
  children: MemoryNode[];
  __vm?: Record<string, (...args: never[]) => unknown>;
}

test('isLargePastedText 判定规则', () => {
  // 1. 空值或短文本不判定为大文本
  assert.equal(isLargePastedText(''), false);
  assert.equal(isLargePastedText('hello world'), false);
  assert.equal(isLargePastedText('a'.repeat(LARGE_TEXT_MIN_CHARS - 1)), false);

  // 2. 超过字符数阈值（500 字符）判定为大文本
  assert.equal(isLargePastedText('a'.repeat(LARGE_TEXT_MIN_CHARS)), true);
  assert.equal(isLargePastedText('a'.repeat(1500)), true);

  // 3. 行数超过 15 行且字符数达到 200
  const fifteenShortLines = Array.from({ length: LARGE_TEXT_MIN_LINES }, (_, i) => `line ${i}: 1234567890`).join('\n');
  assert.ok(fifteenShortLines.length >= 200);
  assert.equal(isLargePastedText(fifteenShortLines), true);

  // 4. 行数多但字符数极少（如连续很多空行）不触发
  const manyEmptyLines = Array.from({ length: 20 }, () => ' ').join('\n');
  assert.equal(isLargePastedText(manyEmptyLines), false);
});

test('resolvePastedDocumentTitle 智能标题提取', () => {
  // 首行代码注释文件名
  assert.equal(
    resolvePastedDocumentTitle('// src/api/user.ts\nconst x = 1;\n'),
    'src/api/user.ts'
  );
  assert.equal(
    resolvePastedDocumentTitle('# script/deploy.py\nimport os\n'),
    'script/deploy.py'
  );

  // Markdown 标题
  assert.equal(
    resolvePastedDocumentTitle('# 系统设计规范说明\n正文内容...'),
    '系统设计规范说明'
  );

  // 首行如果只是括号标点，向下寻找有含义的文本
  assert.equal(
    resolvePastedDocumentTitle('{\n  "version": "1.0.0",\n  "name": "demo"\n}'),
    '"version": "1.0.0",'
  );

  // 空文本回退默认标题
  assert.equal(resolvePastedDocumentTitle('', '自定义文档'), '自定义文档');
});

test('formatDocumentStat 统计格式化', () => {
  assert.equal(formatDocumentStat({ charCount: 450, lineCount: 12 }), '450 字符 · 12 行');
  assert.equal(formatDocumentStat({ charCount: 1500, lineCount: 40 }), '1.5k 字符 · 40 行');
});

test('createPastedDocument 实体生成', () => {
  const content = '// test.ts\nconst a = 10;\nconst b = 20;';
  const doc = createPastedDocument(content, { id: 'test_doc_1' });
  assert.equal(doc.id, 'test_doc_1');
  assert.equal(doc.title, 'test.ts');
  assert.equal(doc.content, content);
  assert.equal(doc.charCount, content.length);
  assert.equal(doc.lineCount, 3);
});

test('composeMessageWithDocuments 组装发送文本', () => {
  const doc = createPastedDocument('console.log("hello");', { title: 'demo.js', id: 'd1' });

  // 1. 无文档时原样返回 trimmed 输入
  assert.equal(composeMessageWithDocuments('  hello lingxi  ', []), 'hello lingxi');

  // 2. 仅有文档无输入提示词
  const composedDocOnly = composeMessageWithDocuments('', [doc]);
  assert.ok(composedDocOnly.includes('[文档: demo.js]'));
  assert.ok(composedDocOnly.includes('```\nconsole.log("hello");\n```'));

  // 3. 同时有输入提示词与文档
  const composed = composeMessageWithDocuments('请帮我优化代码', [doc]);
  assert.ok(composed.startsWith('请帮我优化代码\n\n[文档: demo.js]'));

  // 4. 文档内含 ``` 时自动升档为 ```` 避免 Markdown 解析截断
  const markdownDoc = createPastedDocument('示例：\n```ts\nconst x = 1;\n```', { title: 'guide.md', id: 'd2' });
  const composedBackticks = composeMessageWithDocuments('', [markdownDoc]);
  assert.ok(composedBackticks.includes('````\n示例：\n```ts\nconst x = 1;\n```\n````'));

  // 5. 文档内含 ```` 时继续升档为 5 个反引号，确保往返解析不截断
  const nestedDoc = createPastedDocument('外层：\n````markdown\n```ts\n1\n```\n````', { title: 'nested.md', id: 'd3' });
  const composedNested = composeMessageWithDocuments('参考如下', [nestedDoc]);
  const parsedNested = parseMessageDocuments(composedNested);
  assert.equal(parsedNested.text, '参考如下');
  assert.equal(parsedNested.documents.length, 1);
  assert.equal(parsedNested.documents[0]?.content, nestedDoc.content);
});

test('PastedDocumentCard 组件渲染与交互事件', t => {
  const CardComponent = harness.componentFromSrc('components/chat/PastedDocumentCard.vue');
  const doc = createPastedDocument('// src/index.ts\nconst server = createServer();\nserver.listen(3000);', {
    id: 'doc_card_test_1',
  });

  const emitted: Record<string, unknown[]> = {};
  const root = harness.mountComponent(t, CardComponent, {
    document: doc,
    isDark: true,
    onPreview: () => {
      emitted.preview = (emitted.preview || []).concat(true);
    },
    onExpand: () => {
      emitted.expand = (emitted.expand || []).concat(true);
    },
    onRemove: () => {
      emitted.remove = (emitted.remove || []).concat(true);
    },
  });

  // 1. 验证卡片成功渲染并展示标题
  const cardNode = harness.find(root, node => node.props['data-testid'] === 'pasted-document-card');
  assert.ok(cardNode, '卡片节点必须存在且具有 data-testid="pasted-document-card"');

  const titleNode = harness.find(root, node => node.text.includes('src/index.ts'));
  assert.ok(titleNode, '卡片必须显示文档标题 src/index.ts');

  // 2. 验证统计信息节点
  const statNode = harness.find(root, node => node.text.includes('字符') && node.text.includes('行'));
  assert.ok(statNode, '卡片必须展示统计信息（字符数与行数）');

  // 3. 触发操作按钮
  const buttons = harness.findAll(root, node => node.tag === 'button');
  assert.equal(buttons.length, 3, '卡片应包含预览、展开、删除 3 个按钮');

  const previewBtn = buttons.find(b => String(b.props?.title || '').includes('预览文档'));
  assert.ok(previewBtn && typeof previewBtn.props?.onClick === 'function', '预览按钮必须存在且可点击');
  (previewBtn.props.onClick as (e: unknown) => void)({ stopPropagation: () => {} });
  assert.equal(emitted.preview?.length, 1, '点击卡片必须触发 preview 事件');

  const expandBtn = buttons.find(b => String(b.props?.title || '').includes('转为纯文本'));
  assert.ok(expandBtn && typeof expandBtn.props?.onClick === 'function', '转为纯文本按钮必须存在且可点击');
  (expandBtn.props.onClick as (e: unknown) => void)({ stopPropagation: () => {} });
  assert.equal(emitted.expand?.length, 1, '点击展开按钮必须触发 expand 事件');

  const removeBtn = buttons.find(b => String(b.props?.title || '').includes('移除文档'));
  assert.ok(removeBtn && typeof removeBtn.props?.onClick === 'function', '移除文档按钮必须存在且可点击');
  (removeBtn.props.onClick as (e: unknown) => void)({ stopPropagation: () => {} });
  assert.equal(emitted.remove?.length, 1, '点击移除按钮必须触发 remove 事件');
});

test('PastedDocumentPreviewModal 弹窗渲染与事件触发', t => {
  const ModalComponent = harness.componentFromSrc('components/chat/PastedDocumentPreviewModal.vue');
  const doc = createPastedDocument('function add(a, b) {\n  return a + b;\n}', {
    title: 'math.js',
    id: 'doc_modal_test_1',
  });

  const emitted: Record<string, unknown[]> = {};
  const root = harness.mountComponent(t, ModalComponent, {
    open: true,
    document: doc,
    isDark: false,
    onClose: () => {
      emitted.close = (emitted.close || []).concat(true);
    },
    onExpand: () => {
      emitted.expand = (emitted.expand || []).concat(true);
    },
  });

  // 1. 验证标题展示
  const titleNode = harness.find(root, node => node.text.includes('math.js'));
  assert.ok(titleNode, '弹窗内必须包含文档标题 math.js');

  // 2. 验证内容展示
  const preNode = harness.find(root, node => node.tag === 'pre' && node.text.includes('function add(a, b)'));
  assert.ok(preNode, '弹窗内必须包含 pre 节点展示文档内容');

  // 3. 点击转为纯文本按钮
  const buttons = harness.findAll(root, node => node.tag === 'button');
  const expandBtn = buttons.find(b => String(b.props?.title || '').includes('转为纯文本'));
  assert.ok(expandBtn && typeof expandBtn.props?.onClick === 'function', '转为纯文本按钮必须存在且可点击');
  (expandBtn.props.onClick as (e: unknown) => void)({ stopPropagation: () => {} });
  assert.equal(emitted.expand?.length, 1, '点击转为纯文本按钮必须触发 expand 事件');
});

test('parseMessageDocuments 只按 [文档: 标题] 标记解析文档块', () => {
  // 1. 短消息不收敛
  const shortParsed = parseMessageDocuments('请帮我看下这个问题');
  assert.equal(shortParsed.text, '请帮我看下这个问题');
  assert.equal(shortParsed.documents.length, 0);

  // 2. 没有 [文档: ...] 标记的大文本按原文展示：长度不是折叠依据。
  //    机器生成的提示词（行评论送审等）一律超过阈值，折成卡片用户就没法读了。
  const rawStackTrace = Array.from(
    { length: 20 },
    (_, i) => `at org.springframework.web.filter.OncePerRequestFilter.doFilter(OncePerRequestFilter.java:${100 + i})`
  ).join('\n');
  assert.equal(isLargePastedText(rawStackTrace), true);
  const rawParsed = parseMessageDocuments(rawStackTrace);
  assert.equal(rawParsed.text, rawStackTrace);
  assert.equal(rawParsed.documents.length, 0);

  // 3. composeMessageWithDocuments 往返解析（附带提示词 + 多文档 + 升档四反引号）
  const doc1 = createPastedDocument('const a = 1;\nconst b = 2;', { title: 'a.ts', id: 'd1' });
  const doc2 = createPastedDocument('示例：\n```ts\nconst x = 1;\n```', { title: 'guide.md', id: 'd2' });
  const composed = composeMessageWithDocuments('请对比这两份文档', [doc1, doc2]);
  const roundTrip = parseMessageDocuments(composed);
  assert.equal(roundTrip.text, '请对比这两份文档');
  assert.equal(roundTrip.documents.length, 2);
  assert.equal(roundTrip.documents[0]?.title, 'a.ts');
  assert.equal(roundTrip.documents[0]?.content, doc1.content);
  assert.equal(roundTrip.documents[1]?.title, 'guide.md');
  assert.equal(roundTrip.documents[1]?.content, doc2.content);
});

test('PastedDocumentCard 与 PastedDocumentPreviewModal 在 readonly 模式下隐藏编辑操作', t => {
  const CardComponent = harness.componentFromSrc('components/chat/PastedDocumentCard.vue');
  const ModalComponent = harness.componentFromSrc('components/chat/PastedDocumentPreviewModal.vue');
  const doc = createPastedDocument('// readonly.ts\nexport const ok = true;', { id: 'doc_ro_1' });

  const cardRoot = harness.mountComponent(t, CardComponent, {
    document: doc,
    isDark: false,
    readonly: true,
  });
  const cardButtons = harness.findAll(cardRoot, node => node.tag === 'button');
  assert.equal(cardButtons.length, 1, 'readonly 模式下卡片仅保留预览按钮');

  const modalRoot = harness.mountComponent(t, ModalComponent, {
    open: true,
    document: doc,
    isDark: false,
    readonly: true,
  });
  const modalButtons = harness.findAll(modalRoot, node => node.tag === 'button');
  const expandBtn = modalButtons.find(b => String(b.props?.title || '').includes('转为纯文本'));
  assert.equal(expandBtn, undefined, 'readonly 模式下预览弹窗不显示转为纯文本按钮');
});

test('ChatMessageItem 将用户大文本消息渲染为逻辑文档卡片并支持预览', t => {
  const ChatMessageItem = harness.componentFromSrc('components/chat/ChatMessageItem.vue');
  const largeText = '2026-11-13T23:52:01.481+08\n' + 'x'.repeat(600);
  const composed = composeMessageWithDocuments('请分析这段日志', [
    createPastedDocument(largeText, { title: '2026-11-13T23:52:01.481+08', id: 'd_msg' })
  ]);

  // 1. 附带提示词 + 文档块：同时渲染文档卡片区和简短正文
  const withPromptRoot = harness.mountComponent(t, ChatMessageItem, {
    message: {
      id: 'u1',
      role: 'user',
      content: composed,
      timestamp: Date.now(),
    },
    isDark: false,
  });
  const docsContainer = harness.find(withPromptRoot, n => n.props['data-testid'] === 'user-message-documents');
  assert.ok(docsContainer, '必须渲染 user-message-documents 容器');
  const cards = harness.findAll(docsContainer, n => n.props['data-testid'] === 'pasted-document-card');
  assert.equal(cards.length, 1, '必须收敛为 1 个文档卡片');
  const textNode = harness.find(withPromptRoot, n => n.props['data-testid'] === 'user-message-text');
  assert.ok(textNode && harness.text(textNode).includes('请分析这段日志'), '附带提示词必须保留展示');

  // 2. 没有 [文档: ...] 标记的大文本：按文档样式收敛，点开卡片看全文
  //    （口径由用户拍板：长文本单独折成 doc 卡片，不再原样铺满气泡）
  const rawLargeRoot = harness.mountComponent(t, ChatMessageItem, {
    message: {
      id: 'u2',
      role: 'user',
      content: largeText,
      timestamp: Date.now(),
    },
    isDark: false,
  });
  const rawDocsContainer = harness.find(rawLargeRoot, n => n.props['data-testid'] === 'user-message-documents');
  assert.ok(rawDocsContainer, '无标记的大文本必须收敛成文档样式');
  assert.equal(
    harness.findAll(rawDocsContainer, n => n.props['data-testid'] === 'pasted-document-card').length,
    1,
    '无标记的大文本必须收敛为 1 个文档卡片'
  );
  assert.equal(
    harness.find(rawLargeRoot, n => n.props['data-testid'] === 'user-message-text'),
    undefined,
    '收敛后不再原样铺正文'
  );

  // 3. 短消息保持原样渲染，不出现文档卡片
  const shortRoot = harness.mountComponent(t, ChatMessageItem, {
    message: {
      id: 'u3',
      role: 'user',
      content: '你好，帮我看下报错',
      timestamp: Date.now(),
    },
    isDark: false,
  });
  assert.equal(
    harness.find(shortRoot, n => n.props['data-testid'] === 'user-message-documents'),
    undefined,
    '短消息不应渲染文档卡片区'
  );
  const shortText = harness.find(shortRoot, n => n.props['data-testid'] === 'user-message-text');
  assert.ok(shortText && harness.text(shortText).includes('你好，帮我看下报错'));
});

function installDomStubs(): () => void {
  type DomStubScope = {
    document?: unknown;
    URL?: unknown;
    localStorage?: unknown;
    Document?: unknown;
    ShadowRoot?: unknown;
  };
  const scope = globalThis as unknown as DomStubScope;
  const previous: DomStubScope = {
    document: scope.document,
    URL: scope.URL,
    localStorage: scope.localStorage,
    Document: scope.Document,
    ShadowRoot: scope.ShadowRoot,
  };
  scope.document = { addEventListener() {}, removeEventListener() {} };
  scope.URL = { createObjectURL: () => 'blob:stub', revokeObjectURL() {} };
  scope.localStorage = { getItem: () => null, setItem() {}, removeItem() {} };
  scope.Document = class DocumentStub {};
  scope.ShadowRoot = class ShadowRootStub {};
  return () => {
    for (const key of Object.keys(previous) as Array<keyof DomStubScope>) {
      if (previous[key] === undefined) delete scope[key];
      else scope[key] = previous[key];
    }
  };
}

function mountPausedInputArea(
  t: { after: (fn: () => void) => void },
  props: Record<string, unknown>,
): MemoryNode {
  const restoreDom = installDomStubs();
  try {
    const component = harness.componentFromSrc('components/chat/ChatInputArea.vue', {
      compileId: 'pasted-doc-paused-resume',
      extraStubs: [/ChatInputModelSelector\.vue$/, /ChatInputContextUsage\.vue$/],
      moduleStubs: [
        {
          test: /ChatInputSendButton\.vue$/,
          exports: {
            __esModule: true,
            default: {
              props: ['isSending', 'armed', 'isDark', 'colors', 'onSend'],
              setup: () => () => h('button', { type: 'button', 'data-testid': 'chat-send-button' }),
            },
          },
        },
        {
          test: /services[/\\](interceptor|team|agent|skill)$/,
          exports: {
            default: { get: async () => ({ code: 0, errMsg: 'stub' }), post: async () => ({ code: 0, errMsg: 'stub' }) },
            TeamAPI: { list: async () => ({ code: 0, errMsg: 'stub' }) },
            AgentAPI: { list: async () => ({ code: 0, errMsg: 'stub' }), chatLimits: async () => ({ code: 0, errMsg: 'stub' }) },
            SkillAPI: { list: async () => ({ code: 1, data: [] }) },
          },
        },
        {
          test: /SparkTrail\.vue$/,
          exports: {
            __esModule: true,
            default: {
              setup: (_props: unknown, context: { expose: (api: object) => void }) => {
                context.expose({ ping() {} });
                return () => null;
              },
            },
          },
        },
      ],
    });
    const root = harness.mountComponent(t, component, { isDark: false, hasActiveSession: true, ...props });
    // 必须在 mountComponent 注册 unmount 之后再挂恢复钩子，保证 onBeforeUnmount 时 document 仍有效。
    t.after(restoreDom);
    return root;
  } catch (error) {
    restoreDom();
    throw error;
  }
}

function clickNode(node: MemoryNode | undefined, label: string): void {
  assert.ok(node, `未找到目标节点：${label}`);
  const handler = node.props.onClick as ((event: unknown) => void) | undefined;
  assert.ok(typeof handler === 'function', `节点缺少点击处理器：${label}`);
  handler.call(node, { stopPropagation() {}, preventDefault() {} });
}

test('暂停态仅粘贴文档卡片时显示发送入口，补充提交包含文档围栏，受理后清空且失败保留', async t => {
  const received: string[] = [];
  let accept = false;
  let blurCount = 0;
  const root = mountPausedInputArea(t, {
    pausedActions: {
      resuming: false,
      resume: async (input?: string) => {
        received.push(input ?? '');
        return accept;
      },
    },
    onInputBlur: () => {
      blurCount += 1;
    },
  });
  await nextTick();

  assert.equal(
    harness.find(root, n => n.props['data-testid'] === 'paused-action-send'),
    undefined,
    '无正文也无粘贴文档时不显示发送动作'
  );

  const largeContent = '把第二点拆成两层改，代码量不大\n' + 'x'.repeat(600);
  (root.__vm!.addPastedDocument as (text: string, options?: { title?: string }) => void)(largeContent);
  await nextTick();

  const sendBtn = harness.find(root, n => n.props['data-testid'] === 'paused-action-send');
  assert.ok(sendBtn, '仅粘贴大文本文档卡片时必须展示「发送」补充入口');

  // 1. 受理失败：补充载荷必须包含文档围栏，且卡片保留供重试
  clickNode(sendBtn, 'paused-action-send');
  await nextTick();
  await Promise.resolve();
  assert.equal(received.length, 1);
  const parsed = parseMessageDocuments(received[0]!);
  assert.equal(parsed.text, '');
  assert.equal(parsed.documents.length, 1, '补充正文必须保留 [文档: ...] 围栏');
  assert.equal(parsed.documents[0]?.content, largeContent);
  assert.equal(
    harness.findAll(root, n => n.props['data-testid'] === 'pasted-document-card').length,
    1,
    '受理失败时粘贴文档卡片必须保留'
  );
  assert.equal(blurCount, 0);

  // 2. 受理成功：清空已提交的粘贴文档卡片并同步草稿
  accept = true;
  clickNode(sendBtn, 'paused-action-send');
  await nextTick();
  await Promise.resolve();
  await nextTick();
  assert.equal(received.length, 2);
  assert.equal(
    harness.findAll(root, n => n.props['data-testid'] === 'pasted-document-card').length,
    0,
    '受理成功后已提交的文档卡片必须清空'
  );
  assert.equal(blurCount, 1);
});

test('暂停态正文与粘贴文档一起作为补充提交，在途新输入保留；点击继续不清空未提交内容', async t => {
  const received: string[] = [];
  let release!: (accepted: boolean) => void;
  const root = mountPausedInputArea(t, {
    pausedActions: {
      resuming: false,
      resume: (input?: string) => {
        received.push(input ?? '');
        return new Promise<boolean>(resolve => {
          release = resolve;
        });
      },
    },
  });
  await nextTick();

  const setInputText = root.__vm!.setInputText as (text: string) => void;
  const getInputText = root.__vm!.getInputText as () => string;
  const addPastedDocument = root.__vm!.addPastedDocument as (text: string, options?: { title?: string }) => void;

  const doc1 = '第一份方案内容\n' + 'a'.repeat(550);
  const doc2 = '请求在途新粘贴的文档\n' + 'b'.repeat(550);

  setInputText('按下面说明调整');
  addPastedDocument(doc1, { title: '方案一' });
  await nextTick();

  clickNode(harness.find(root, n => n.props['data-testid'] === 'paused-action-send'), 'paused-action-send');
  await nextTick();
  assert.equal(received.length, 1);
  const parsed = parseMessageDocuments(received[0]!);
  assert.equal(parsed.text, '按下面说明调整');
  assert.equal(parsed.documents.length, 1);
  assert.equal(parsed.documents[0]?.title, '方案一');
  assert.equal(parsed.documents[0]?.content, doc1);

  // 在途期间用户写了下一轮草稿并新贴了一份文档：受理完成后只清已提交的那一份
  setInputText('下一轮再处理的问题');
  addPastedDocument(doc2, { title: '方案二' });
  await nextTick();

  release(true);
  await Promise.resolve();
  await nextTick();

  assert.equal(getInputText(), '下一轮再处理的问题', '在途新敲的字不得被吞掉');
  const remainingCards = harness.findAll(root, n => n.props['data-testid'] === 'pasted-document-card');
  assert.equal(remainingCards.length, 1, '已提交文档清除，在途新贴的文档必须保留');
  assert.ok(harness.text(remainingCards[0]!).includes('方案二'));

  // 点击「继续」（不带补充）必须传空串且保留输入框里的正文与文档卡片
  clickNode(harness.find(root, n => n.props['data-testid'] === 'paused-action-resume'), 'paused-action-resume');
  await nextTick();
  release(true);
  await Promise.resolve();
  await nextTick();

  assert.equal(received.at(-1), '');
  assert.equal(getInputText(), '下一轮再处理的问题', '点继续不带补充时不得清空正文');
  assert.equal(
    harness.findAll(root, n => n.props['data-testid'] === 'pasted-document-card').length,
    1,
    '点继续不带补充时不得清空文档卡片'
  );
});
