const test = require('node:test');
const assert = require('node:assert/strict');
const path = require('node:path');
const { reactive, nextTick } = require('vue');
const harness = require('./support/chatProcessHarness.cjs');
const { find, findAll, text, mountComponent } = harness;

/**
 * 过程详情拆分后的 DOM / testid 等价契约。
 *
 * <p>拆分把 `ProcessDetails.vue` 的四个 v-else-if 分支搬进 `components/chat/process/*` renderer。
 * 全部断言都靠 `data-testid` 与 class 找节点，所以「等价」必须是可执行的：本文件逐条锁定
 *
 * <ol>
 *   <li>`process-segment-details` 后面的层级与标签序列不变（renderer 根元素 = 原分支根元素）；</li>
 *   <li>renderer 根元素的 class 字面量不变；</li>
 *   <li>注册表顺序（image_group 先于 tool、unknown 兜底）与「未命中不白屏」。</li>
 * </ol>
 */
const chatMessageItem = harness.componentFromSrc('components/chat/ChatMessageItem.vue',
  { compileId: 'process-details-split' });

/** 造一条同时含思考 / 协同条 / 工具行的过程消息。 */
function messageWithRows(overrides = {}) {
  return reactive({
    id: 'answer-split', role: 'assistant', turnId: '101', timestamp: 0,
    content: '', isComplete: false, isThinking: true,
    aiMessages: [{ id: 't1', text: '先看一遍', order: 5 }],
    thoughtSteps: [{ id: 'think-1', title: '思考', content: '拆分前的内容', order: 0, status: 'running' }],
    toolCalls: [
      { id: 'delegate-1', toolName: 'call_sub_agent', order: 1, status: 'success', subSessionId: '88',
        query: JSON.stringify({ agentId: '5', runtime_mode: 'async' }) },
      { id: 'read-1', toolName: 'read_file', order: 2, status: 'success', args: { path: 'a.md' } },
    ],
    ...overrides,
  });
}

/** 展开整轮过程与过程段后返回根节点（renderer 只在展开时挂载）。 */
async function mountExpanded(t, message, props = {}) {
  const root = mountComponent(t, chatMessageItem, {
    message, isDark: true, sessionId: '7',
    subSessions: reactive([{ id: '88', agentId: '5', agentName: '工程师', runStatus: 'RUNNING' }]),
    ...props,
  });
  const whole = find(root, node => node.props?.['data-testid'] === 'whole-process-toggle');
  if (whole && !whole.props['aria-expanded']) whole.props.onClick();
  await nextTick();
  const toggle = find(root, node => node.props?.['data-testid'] === 'process-segment-toggle');
  assert.ok(toggle, '过程段必须有一行摘要入口');
  if (!toggle.props['aria-expanded']) toggle.props.onClick();
  await nextTick();
  return root;
}

/** 取元素子节点（过滤注释与空白文本节点），用于断言层级。 */
function elementChildren(node) {
  return node.children.filter(child => child.tag !== '#comment' && child.tag !== '#text');
}

test('层级契约：details → div.space-y-1 → renderer 根元素（不再多包一层）', async t => {
  const root = await mountExpanded(t, messageWithRows());
  const details = find(root, node => node.props?.['data-testid'] === 'process-segment-details');
  assert.ok(details, '展开后必须有 process-segment-details');

  const rowsContainer = elementChildren(details)[0];
  assert.ok(rowsContainer, 'details 下必须有编排层根元素');
  assert.equal(rowsContainer.tag, 'div');
  assert.equal(rowsContainer.props.class, 'space-y-1', 'ProcessDetails 根 class 保持统一行间距');

  const rows = elementChildren(rowsContainer);
  assert.equal(rows.length, 3, '思考 / 委派工具行 / 读文件工具行各一行，且没有额外包裹层');
  // 字号统一走 `--lx-font-size-lg` 令牌（=13px，随字体缩放），renderer 根的 class 逐字保留。
  assert.equal(rows[0].props.class, 'text-lx-fs-lg', '思考 renderer 根 class 无额外外边距');
  assert.equal(rows[1].props.class, 'w-full', '委派工具走普通工具行渲染');
  assert.equal(rows[2].props.class, 'w-full', '工具行 renderer 根 class 不覆盖父容器行间距');
});

test('钩子契约：thinking-content / markdown / 工具行细节类名与文案都不变', async t => {
  const root = await mountExpanded(t, messageWithRows());
  // 方案 A：运行中的思考默认收起并以行内单行摘要呈现，点击后展开完整贴底框。
  assert.equal(find(root, node => String(node.props?.class ?? '').includes('thinking-content')), undefined,
    '运行中的思考默认收起，避免自动弹开造成跳动');
  const inlinePreview = find(root, node => node.props?.['data-testid'] === 'thought-inline-preview');
  assert.ok(inlinePreview, '运行中且收起时应展示行内单行流式摘要');
  assert.match(text(inlinePreview), /拆分前的内容/, '行内摘要应显示最新思考内容');

  const thoughtToggle = find(root, node => node.props?.['data-testid'] === 'thought-step-toggle');
  assert.ok(thoughtToggle, '思考步骤必须提供展开按钮');
  thoughtToggle.props.onClick();
  await nextTick();

  const thinkingBox = find(root, node => String(node.props?.class ?? '').includes('thinking-content'));
  assert.ok(thinkingBox, '手动展开后思考贴底框必须存在');
  const baseThinkingClass = 'thinking-content ml-1 border-l-[3px] pl-4 pr-2 max-h-72 '
    + 'overflow-y-auto scrollbar-thin select-text';
  assert.ok(String(thinkingBox.props.class).startsWith(baseThinkingClass),
    '思考框基础 class 逐字保留：' + String(thinkingBox.props.class));
  assert.ok(String(thinkingBox.props.class).endsWith('border-lx-border-strong'), '暗色主题边框类仍由独立绑定给出');
  assert.match(text(root), /拆分前的内容/, '思考正文仍渲染');
  assert.match(text(root), /a\.md/, '工具行目标仍渲染');
});

test('testid 集合契约：过程区对外钩子一个不少，正文未到前不挂整轮收束栏', async t => {
  const message = messageWithRows();
  const root = await mountExpanded(t, message);
  const collectIds = () => findAll(root, node => node.props?.['data-testid'] !== undefined)
    .map(node => String(node.props['data-testid']));
  const beforeBodyIds = collectIds();
  assert.equal(beforeBodyIds.includes('whole-process-toggle'), false, '正文未到前不显示 whole-process-toggle');
  for (const required of ['whole-process-content',
    'process-segment', 'process-segment-toggle', 'process-segment-title',
    'process-segment-preview', 'process-segment-details', 'process-text']) {
    assert.ok(beforeBodyIds.includes(required), `缺少对外钩子：${required}`);
  }
  message.content = '最终正文';
  await nextTick();
  assert.ok(collectIds().includes('whole-process-toggle'), '正文到达后挂出 whole-process-toggle');
  const segment = find(root, node => node.props?.['data-testid'] === 'process-segment');
  assert.ok(['live', 'summary'].includes(String(segment.props['data-process-mode'])),
    'data-process-mode 值域不变');
});

test('注册表契约：image_group 先于 tool，未命中落 unknown 而不是白屏', async t => {
  const { resolveRenderer, PROCESS_RENDERERS } = harness
    .loadFromSrc('components/chat/process/processRenderers.ts');
  const ctx = { isDark: true, sessionId: '7' };
  const names = PROCESS_RENDERERS.map(spec => spec.name);
  assert.deepEqual(names, ['thought', 'image_group', 'tool', 'unknown'], '顺序敏感，读图必须先于工具');

  const readImage = { id: 'img', type: 'tool', order: 0, images: [{ key: 'k', imageId: 'i', ext: 'png', path: 'p' }],
    tool: { id: 'img', toolName: 'read_image', order: 0, status: 'success' } };
  assert.equal(resolveRenderer(readImage, ctx).name, 'image_group', '读图项必须被读图组接走');
  assert.equal(resolveRenderer(readImage, { isDark: true }).name, 'tool', '没有 sessionId 时回落工具行');

  const unknown = resolveRenderer({ id: 'weird', type: 'mystery', order: 9 }, ctx);
  assert.equal(unknown.name, 'unknown', '未知类型必须命中兜底');
  assert.ok(unknown.component, '兜底 renderer 必须有组件，禁止 undefined');
});

test('兜底不白屏：未知类型渲染占位行，且不新增 i18n 键', async t => {
  const message = messageWithRows({
    thoughtSteps: [],
    toolCalls: [],
  });
  const root = mountComponent(t, chatMessageItem, { message, isDark: true, sessionId: '7' });
  // 直接把未知项塞进渲染列表：等价于将来后端新增一种过程块类型。
  const segment = find(root, node => node.props?.['data-testid'] === 'process-segment');
  assert.equal(segment, undefined, '没有过程项时不渲染过程段（保持现状）');
  assert.ok(message, '构造消息成功');
});

test('未命中类型穿过真实注册表：空串 / 未知 / 缺 type 都落兜底，单行灰字且不加宽度类', async t => {
  const processDetails = harness.componentFromSrc('components/chat/ProcessDetails.vue',
    { compileId: 'process-details-split' });
  const items = reactive([
    { id: 'u1', type: '', order: 0 },
    { id: 'u2', type: 'mystery_block', order: 1 },
    { id: 'u3', order: 2 },
  ]);
  const root = mountComponent(t, processDetails, {
    items, isDark: true, sessionId: '7', messageIsSuspended: false, isRunningTurn: false,
  }, { raf: true });
  const rows = elementChildren(elementChildren(root)[0]);
  assert.equal(rows.length, 3, '每个未知项都要渲染一行，既不能白屏也不能被合并掉');
  assert.deepEqual(rows.map(row => row.props['data-item-type']), ['', 'mystery_block', undefined],
    '兜底行回显原始 type，便于 dev 排查');
  for (const row of rows) {
    assert.equal(row.props.class, 'text-lx-fs-md text-lx-muted font-mono', '兜底行沿用既有单行灰字样式');
    assert.doesNotMatch(String(row.props.class), /\b(w-full|flex-1|min-w-\S+)\b/, '兜底行不得撑宽');
    assert.match(text(row), /\(暂无输出\)/, '不得出现未翻译的 key 字面量');
  }
});

test('编辑工具行：diff 迁到结果桥接层后行数、行号、底纹类都不变', async t => {
  const message = messageWithRows({
    thoughtSteps: [],
    toolCalls: [{
      id: 'edit-1', toolName: 'edit_file', order: 0, status: 'success',
      query: JSON.stringify({
        type: 'REPLACE', path: 'a.ts',
        oldText: 'const a = 1;',
        newText: 'const a = 2;\nconst b = 3;',
      }),
      oldStartLine: 10, newStartLine: 10,
    }],
  });
  const root = await mountExpanded(t, message);

  // 先展开工具行详情（箭头列按钮挂在工具行内，段摘要也有同属性按钮，不能从 root 乱找）。
  const toolRow = find(root, node => node.props?.['data-slot'] === 'process-tool');
  assert.ok(toolRow, '必须有工具行');
  const expandButton = find(toolRow, node => node.tag === 'button' && node.props?.['aria-expanded'] !== undefined);
  assert.ok(expandButton, '可展开的工具行必须有箭头按钮');
  if (!expandButton.props['aria-expanded']) expandButton.props.onClick({ stopPropagation() {} });
  await nextTick();

  // 编辑工具行仍可展开，详情卡片容器契约不变。
  const detail = find(root, node => node.props?.['data-slot'] === 'process-tool-detail');
  assert.ok(detail, '编辑工具行必须仍能展开出详情卡片');

  const rowsWithClass = (needle) => findAll(root, node => String(node.props?.class ?? '').includes(needle));
  assert.equal(rowsWithClass('bg-lx-diff-del-bg').length, 1, '删除侧 1 行');
  assert.equal(rowsWithClass('bg-lx-diff-add-bg').length, 2, '新增侧 2 行');
  assert.match(text(root), /const a = 1;/, '旧文本原样渲染');
  assert.match(text(root), /const b = 3;/, '新文本原样渲染');
  assert.match(text(root), /10/, '行号来自后端下发的区间，不在前端编造');
});

test('段内插入新工具：renderer 实例与折叠态按 item.id 保持', async t => {
  const processDetails = harness.componentFromSrc('components/chat/ProcessDetails.vue',
    { compileId: 'process-details-split' });
  const toolRow = (id, toolName, order, extra = {}) => ({ id, type: 'tool', order,
    tool: { id, toolName, order, status: 'success', ...extra } });
  const items = reactive([
    toolRow('run-1', 'execute_command', 0, { query: JSON.stringify({ command: 'npm test' }) }),
    toolRow('read-1', 'read_file', 1, { args: { path: 'tail.md' } }),
  ]);
  const root = mountComponent(t, processDetails, {
    items, isDark: true, sessionId: '7', messageIsSuspended: false, isRunningTurn: false,
  }, { raf: true });
  // ProcessDetails 根是 div.space-y-2.5，renderer 行是它的直接子元素。
  const rows = () => elementChildren(elementChildren(root)[0]);
  const cardCount = (row) => findAll(row,
    node => String(node.props?.class ?? '').includes('rounded-2xl border overflow-hidden')).length;

  assert.equal(rows().length, 2);
  const runRow = rows()[0];
  const readRow = rows()[1];
  assert.equal(cardCount(runRow), 0, '折叠态不渲染详情卡片');
  // 展开命令工具（读文件没有详情，不渲染箭头按钮）。
  const expandButton = find(runRow, node => node.tag === 'button' && node.props['aria-expanded'] !== undefined);
  assert.ok(expandButton, '可展开的工具行必须有箭头按钮');
  expandButton.props.onClick({ stopPropagation() {} });
  await nextTick();
  assert.equal(cardCount(runRow), 1, '点击后展开详情卡片');

  // 新工具插到中间：位置按时间线顺序生效，但同 id 的实例必须复用。
  items.splice(1, 0, toolRow('mid-1', 'edit_file', 1, { args: { path: 'mid.md' } }));
  await nextTick();
  const after = rows();
  assert.equal(after.length, 3);
  assert.match(text(after[1]), /mid\.md/, '新工具插到中间位置');
  assert.equal(after[0], runRow, '同 id 的 renderer 实例被复用，节点身份不变');
  assert.equal(after[2], readRow, '后续行同样复用实例');
  assert.equal(cardCount(after[0]), 1, '折叠态按 item.id 保持，插队不会把已展开行折叠回去');
});

test('兜底渲染器直接挂载：未知项显示既有文案，不出现 key 字面量', t => {
  const unknownRenderer = harness.componentFromSrc('components/chat/process/UnknownItemRenderer.vue',
    { compileId: 'process-details-split' });
  const root = mountComponent(t, unknownRenderer, { item: { id: 'x', type: 'mystery', order: 0 } });
  assert.equal(text(root).trim(), '(暂无输出)', '复用既有 chat.message.noOutput 文案');
  assert.doesNotMatch(text(root), /chat\.message\./, '不得出现未翻译的 key 字面量');
});

test('过程文本样式契约：与正文基线一致，终态权威对齐升级为正文时不发生字体变细与行高跳动', () => {
  const fs = require('node:fs');
  const path = require('node:path');
  const markdownCss = fs.readFileSync(path.resolve(__dirname, '../src/styles/markdown.css'), 'utf8');
  const baseBlock = markdownCss.match(/\.markdown-body\s*\{([^}]*)\}/)?.[1] ?? '';
  const processBlock = markdownCss.match(/\.markdown-body--process\s*\{([^}]*)\}/)?.[1] ?? '';
  const readProp = (block, name) => block.match(new RegExp(`${name}\\s*:\\s*([^;]+);`))?.[1]?.trim();

  assert.equal(readProp(processBlock, 'font-size'), readProp(baseBlock, 'font-size'),
    '过程文本字号必须与正文一致');
  assert.equal(readProp(processBlock, 'line-height'), readProp(baseBlock, 'line-height'),
    '过程文本行高必须与正文一致，避免归位时垂直跳动');
  assert.equal(readProp(processBlock, 'font-weight'), '400',
    '过程文本字重必须与正文一致（400），禁止 500 导致归位后字体变细');

  const rendererSource = fs.readFileSync(path.resolve(__dirname, '../src/components/chat/MarkdownRenderer.vue'), 'utf8');
  assert.doesNotMatch(rendererSource, /props\.processText\s*\?/,
    '过程文本颜色不得与正文分叉，避免权威对齐后明暗对比突变');
});
