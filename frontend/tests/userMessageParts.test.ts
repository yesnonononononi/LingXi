import test from 'node:test';
import assert from 'node:assert/strict';
import {createRequire} from 'node:module';
import {parseUserMessageParts} from '../src/utils/userMessageParts.js';
import {useLineReviewPopover} from '../src/composables/useLineReviewPopover.js';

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
}

/** 行评论送审的真实 prompt 形状（与后端 LineReviewPrompt.render 输出一致）。 */
const LINE_REVIEW_PROMPT = [
  '请处理下面这些代码行评论：评论就是要求，逐条给出结论。',
  '',
  '- [docker-compose.yml:3-5](D:/Code/LingXi/docker-compose.yml:3) 当前内容：',
  '    3 | # milvus:',
  '    4 | image: milvusdb/milvus:v2.4.6',
  '    5 | container_name: LingXi-milvus',
  '  评论：这三行先别删，我要确认版本',
  '- [App.java:12](D:/Code/LingXi/src/App.java:12) 当前内容：',
  '    12 | public class App {}',
  '  评论：类名要改',
].join('\n');

test('parseUserMessageParts 把行评论块折成占位标签并保留头部正文', () => {
  const parts = parseUserMessageParts(LINE_REVIEW_PROMPT);
  assert.equal(parts.length, 2);

  const [head, review] = parts;
  assert.equal(head?.kind, 'text');
  assert.ok((head as {text: string}).text.includes('请处理下面这些代码行评论'));

  assert.equal(review?.kind, 'lineReview');
  const items = (review as {items: {fileName: string; filePath: string; start: number; end: number; code: string[]; comment: string}[]}).items;
  assert.equal(items.length, 2);

  assert.equal(items[0]?.fileName, 'docker-compose.yml');
  assert.equal(items[0]?.filePath, 'D:/Code/LingXi/docker-compose.yml');
  assert.equal(items[0]?.start, 3);
  assert.equal(items[0]?.end, 5);
  assert.deepEqual(items[0]?.code, ['# milvus:', 'image: milvusdb/milvus:v2.4.6', 'container_name: LingXi-milvus']);
  assert.equal(items[0]?.comment, '这三行先别删，我要确认版本');

  // 单行评论：区间两端相等，链接落点就是这一行
  assert.equal(items[1]?.start, 12);
  assert.equal(items[1]?.end, 12);
  assert.equal(items[1]?.comment, '类名要改');
});

test('parseUserMessageParts 不误伤长得像块但内容不全的文本', () => {
  const notABlock = '- [a.ts:1](D:/x/a.ts:1) 当前内容：\n\n普通说明文字';
  const parts = parseUserMessageParts(notABlock);
  assert.equal(parts.length, 1);
  assert.equal(parts[0]?.kind, 'text');
  assert.ok((parts[0] as {text: string}).text.includes('- [a.ts:1](D:/x/a.ts:1) 当前内容：'));
});

test('parseUserMessageParts 支持多行评论', () => {
  const prompt = [
    '- [a.ts:7](D:/x/a.ts:7) 当前内容：',
    '    7 | const x = 1;',
    '  评论：第一行',
    '第二行补充',
  ].join('\n');
  const parts = parseUserMessageParts(prompt);
  assert.equal(parts.length, 1);
  const items = (parts[0] as {items: {comment: string}[]}).items;
  assert.equal(items[0]?.comment, '第一行\n第二行补充');
});

test('parseUserMessageParts 容忍块头尾注、缩进与冒号的写法差异', () => {
  // 后端措辞/排版微调（尾注改成「内容：」、单空格缩进、半角冒号、行首 `*`、无尾注）
  // 都不能让折叠失效：块头只锤 `[文本](路径:行号)`。
  const prompt = [
    '* [a.ts:7](D:/x/a.ts:7) 内容：',
    ' 7 | const x = 1;',
    ' 评论: 冒号换半角',
    '- [b.ts:2](D:/x/b.ts:2)',
    '\t2｜全角竖线',
    '\t评论：缩进用 tab',
  ].join('\n');
  const parts = parseUserMessageParts(prompt);
  assert.equal(parts.length, 1);
  assert.equal(parts[0]?.kind, 'lineReview');
  const items = (
    parts[0] as {items: {fileName: string; start: number; end: number; code: string[]; comment: string}[]}
  ).items;
  assert.equal(items.length, 2);

  assert.equal(items[0]?.fileName, 'a.ts');
  assert.equal(items[0]?.start, 7);
  assert.equal(items[0]?.end, 7);
  assert.deepEqual(items[0]?.code, ['const x = 1;']);
  assert.equal(items[0]?.comment, '冒号换半角');

  assert.equal(items[1]?.fileName, 'b.ts');
  assert.equal(items[1]?.start, 2);
  assert.equal(items[1]?.end, 2);
  assert.deepEqual(items[1]?.code, ['全角竖线']);
  assert.equal(items[1]?.comment, '缩进用 tab');
});

test('parseUserMessageParts 从块头标签取区间，只带评论没有代码行也算数', () => {
  const prompt = [
    '- [c.ts:10-14](D:/x/c.ts:10) 当前内容：',
    '  评论：只带评论不带原文',
    '- [d.ts:20-18](D:/x/d.ts:20) 当前内容：',
    '    20 | const y = 2;',
    '  评论：标签区间倒挂就按代码行数推',
  ].join('\n');
  const parts = parseUserMessageParts(prompt);
  assert.equal(parts.length, 1);
  assert.equal(parts[0]?.kind, 'lineReview');
  const items = (
    parts[0] as {items: {start: number; end: number; code: string[]}[]}
  ).items;
  assert.equal(items.length, 2);

  assert.equal(items[0]?.start, 10);
  assert.equal(items[0]?.end, 14, '区间写在标签里，不靠代码行数推');
  assert.deepEqual(items[0]?.code, []);

  assert.equal(items[1]?.start, 20);
  assert.equal(items[1]?.end, 20, '标签区间倒挂时回落成单行');
});

test('parseUserMessageParts 按顺序分派文本、文档标记与长文本', () => {
  // 短文本保持原样
  assert.deepEqual(
    parseUserMessageParts('你好，帮我看下报错').map(part => part.kind),
    ['text']
  );

  // 显式 [文档: 标题] 标记仍是文档卡片
  const withDocument = '请分析这段日志\n\n[文档: app.log]\n```\n' + 'x'.repeat(600) + '\n```';
  assert.deepEqual(parseUserMessageParts(withDocument).map(part => part.kind), ['text', 'document']);

  // 无标记的超长纯文本收敛成文档样式（用户要求：长文本单独折成 doc 卡片）
  const longText = Array.from({length: 20}, (_, i) => `at Frame${i}.doFilter(Frame${i}.java:${i})`).join('\n');
  const longParts = parseUserMessageParts(longText);
  assert.deepEqual(longParts.map(part => part.kind), ['longText']);
  assert.equal((longParts[0] as {document: {lineCount: number}}).document.lineCount, 20);
});

test('行评论浮层同一时刻只有一个', () => {
  const popover = useLineReviewPopover();

  popover.activate('a');
  assert.equal(popover.isActive('a'), true);

  // 抢占：B 打开时 A 必须当帧关掉，否则相邻标签的浮层会叠成一摞
  popover.activate('b');
  assert.equal(popover.isActive('a'), false);
  assert.equal(popover.isActive('b'), true);

  // 非持有者的延迟关闭不能误关别人的浮层
  popover.deactivate('a');
  assert.equal(popover.isActive('b'), true);

  popover.deactivate('b');
  assert.equal(popover.isActive('b'), false);
});

test('ChatMessageItem 把一条消息的多条行评论合并成一个评论集入口', async t => {
  const ChatMessageItem = harness.componentFromSrc('components/chat/ChatMessageItem.vue');
  const root = harness.mountComponent(t, ChatMessageItem, {
    message: {id: 'u_lr', role: 'user', content: LINE_REVIEW_PROMPT, timestamp: Date.now()},
    isDark: false,
  });

  const group = harness.find(root, node => node.props['data-testid'] === 'user-message-line-review');
  assert.ok(group, '必须渲染行评论占位区');

  const sets = harness.findAll(root, node => node.props['data-testid'] === 'user-line-review-set');
  assert.equal(sets.length, 1, '一条消息的两条评论只出一个评论集入口，不再逐条铺标签');
  // 文案跟当前语言走，断言只钉「条数被渲染出来」，不钉具体措辞
  assert.match(harness.text(sets[0] as MemoryNode), /2\s*(条|Comments)/);
  assert.equal((sets[0] as MemoryNode).props['aria-expanded'], false, '默认收起');

  const textNode = harness.find(root, node => node.props['data-testid'] === 'user-message-text');
  assert.ok(textNode && harness.text(textNode).includes('请处理下面这些代码行评论'), '头部说明保留为正文');

  assert.equal(
    harness.find(root, node => node.props['data-testid'] === 'user-message-documents'),
    undefined,
    '行评论消息不得折成文档卡片'
  );
});

test('评论集卡片按文件分组摊平每条评论：文件名不重复、代码与评论逐条对齐', async t => {
  const Card = harness.componentFromSrc('components/chat/UserLineReviewCard.vue');
  const opened: number[] = [];
  const root = harness.mountComponent(t, Card, {
    items: [
      {id: 'a', fileName: 'docker-compose.yml', filePath: 'D:/Code/LingXi/docker-compose.yml', start: 3, end: 5, code: ['# milvus:', 'image: x'], comment: '这三行先别删'},
      {id: 'b', fileName: 'docker-compose.yml', filePath: 'D:/Code/LingXi/docker-compose.yml', start: 52, end: 52, code: ['agent-service:'], comment: '删了'},
      // 换文件必须重新标一次文件名，否则读的人不知道后两条评论落在哪
      {id: 'c', fileName: 'App.java', filePath: 'D:/Code/LingXi/src/App.java', start: 12, end: 12, code: ['public class App {}'], comment: '类名要改'}
    ],
    onOpenFile: (item: {start: number}) => opened.push(item.start)
  });

  const fileNames = harness.findAll(root, node => node.props['data-testid'] === 'user-line-review-file');
  assert.deepEqual(fileNames.map(node => harness.text(node as MemoryNode).trim()), ['docker-compose.yml', 'App.java'],
    '同文件的两条评论共用一次文件名，换文件时重新标注');

  const codes = harness.findAll(root, node => node.props['data-testid'] === 'user-line-review-code');
  assert.deepEqual(codes.map(node => harness.text(node as MemoryNode).trim()),
    ['# milvus:\nimage: x', 'agent-service:', 'public class App {}'],
    '每条评论各一段代码，按原顺序');

  const comments = harness.findAll(root, node => node.props['data-testid'] === 'user-line-review-comment');
  assert.deepEqual(comments.map(node => harness.text(node as MemoryNode).trim()), ['这三行先别删', '删了', '类名要改']);

  // 只有文件名可点：代码块是只读可滚区，点它不许跳预览（会抢走滚动手势）
  assert.equal(codes[2]?.props.onClick, undefined, '代码块不接受点击跳转');
  (fileNames[1] as MemoryNode).props.onClick?.();
  assert.deepEqual(opened, [12], '点文件名定位到该条评论的起始行');
});
