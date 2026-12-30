const test = require('node:test');
const assert = require('node:assert/strict');


const path = require('node:path');
const { reactive, nextTick, watch, h, ref } = require('vue');
// 挂载 harness 已收敛到 tests/support/chatProcessHarness.cjs：唯一 stub 清单 + 目录递归真实加载。
const { find, findAll, text, mountComponent, loadModule, readSource } = require('./support/chatProcessHarness.cjs');

/**
 * 编译真实 .vue / .ts，只替换子组件与浏览器依赖。
 *
 * <p>白名单语义由 harness 统一维护：`components/chat/**`（含 `chat/process/`）下的 `.vue`
 * 默认真实加载，只有 harness 里显式列出的才走桩。新增 renderer 因此不会被静默吞成空壳。</p>
 */
function loadChatModule(filename, realPlanCards = false, extraStubs = []) {
  return loadModule(filename, { realPlanCards, extraStubs, compileId: 'chat-process-collapse' });
}

function loadComponent() {
  return loadChatModule(path.resolve(__dirname, '../src/components/chat/ChatMessageItem.vue')).default;
}

test('委派任务：实时快照先于摘要到达，首帧与回查后始终保持任务样式', async t => {
  const { TurnStreamReducer } = loadChatModule(path.resolve(__dirname, '../src/views/chat/turnStreamReducer.ts'));
  const { upsertTurnViewIntoMessages } = loadChatModule(path.resolve(__dirname, '../src/views/chat/blockProjection.ts'));
  const messages = reactive([]);
  const turn = ref(null);
  const Item = loadComponent();
  const root = mountComponent(t, { setup: () => () => h('main', messages.map(message =>
    h(Item, { key: message.id, message, turn: turn.value, isDark: false, taskRecipientName: 'QA 工程师' }))) }, {});
  const reducer = new TurnStreamReducer(messages, { sessionId: '88' });
  const view = { sessionId: '88', turnId: '800', parentTurnId: '700', status: 'RUNNING',
    viewVersion: '1', userMessage: '核验任务详情', userMessageId: '801', blocks: [] };
  reducer.consume({ type: 'TURN_SNAPSHOT', sessionId: '88', turnId: '800', viewVersion: '1', view });
  await nextTick();
  assert.equal(turn.value, null, '前提：快照到达时轮次摘要仍未返回');
  const task = find(root, node => node.props?.['data-testid'] === 'delegated-task');
  assert.ok(task, '首帧必须直接渲染下发任务');
  assert.ok(text(task).includes('@QA 工程师'));
  assert.ok(text(task).includes('核验任务详情'));
  assert.equal(find(root, node => node.props?.['data-testid'] === 'user-message-bubble'), undefined,
    '摘要缺失时不能闪现浅蓝用户气泡');

  turn.value = { turnId: '800', parentTurnId: '700', status: 'RUNNING' };
  upsertTurnViewIntoMessages(messages, { ...view, viewVersion: '2' });
  await nextTick();
  assert.equal(find(root, node => node.props?.['data-testid'] === 'delegated-task'), task,
    '摘要补齐和历史回查不能重建任务节点');
  assert.equal(messages.filter(message => message.role === 'user').length, 1);
});

test('委派任务：历史首屏与已有用户消息补齐都保留父轮次身份', async t => {
  const { upsertTurnViewIntoMessages } = loadChatModule(path.resolve(__dirname, '../src/views/chat/blockProjection.ts'));
  const view = { sessionId: '88', turnId: '800', parentTurnId: '700', status: 'COMPLETED',
    viewVersion: '1', userMessage: '历史任务详情', blocks: [] };
  const messages = reactive([]);
  upsertTurnViewIntoMessages(messages, view);
  const root = mountComponent(t, loadComponent(), { message: messages[0], isDark: true });
  assert.ok(find(root, node => node.props?.['data-testid'] === 'delegated-task'));
  const existing = reactive([{ id: 'existing', role: 'user', turnId: '800', content: '历史任务详情', timestamp: 0 }]);
  const original = existing[0];
  upsertTurnViewIntoMessages(existing, view);
  assert.equal(existing[0], original, '补齐身份不能替换已有消息对象');
  assert.equal(original.parentTurnId, '700');
});

test('委派任务：普通用户提问不因任务文案被误判，旧视图仍使用权威摘要', async t => {
  const Item = loadComponent();
  const message = { id: 'user', role: 'user', turnId: '800', content: '你有一条待处理任务，请查收', timestamp: 0 };
  const ordinary = mountComponent(t, Item, { message: { ...message, parentTurnId: null }, isDark: false });
  assert.ok(find(ordinary, node => node.props?.['data-testid'] === 'user-message-bubble'));
  assert.equal(find(ordinary, node => node.props?.['data-testid'] === 'delegated-task'), undefined);
  const legacy = mountComponent(t, Item, { message, turn: { turnId: '800', parentTurnId: '700' }, isDark: false });
  assert.ok(find(legacy, node => node.props?.['data-testid'] === 'delegated-task'));
});

/** 按内容定位某个思考步骤的滚动框（一个消息里可能同时有多段思考）。 */
function resolveThinkingBox(root, marker) {
  return find(root, node =>
    String(node.props?.class ?? '').includes('thinking-content') && text(node).includes(marker));
}

/** 展开当前挂载树里所有未展开的思考步骤（思考默认收起，需手动展开才渲染正文框）。 */
async function expandAllThoughts(root) {
  for (const btn of findAll(root, node => node.props?.['data-testid'] === 'thought-step-toggle')) {
    if (!btn.props['aria-expanded']) btn.props.onClick();
  }
  await nextTick();
}

/** 伪元素没有布局，手动给出滚动几何：`overflow` 为内容高度超出可视高度的部分。 */
function layoutThinkingBox(box, contentHeight, viewportHeight, scrollTop = 0) {
  box.scrollHeight = contentHeight;
  box.clientHeight = viewportHeight;
  box.scrollTop = scrollTop;
  return box;
}

function mount(t, message, props = {}) {
  return mountComponent(t, loadComponent(), { message, isDark: true, ...props });
}


function message(overrides = {}) {
  return reactive({
    id: 'answer-1', role: 'assistant', turnId: '101', timestamp: 0,
    content: '最终正文', isComplete: true,
    aiMessages: [{ id: 'progress-1', text: '先检查是否已安装', order: 1 }],
    ...overrides,
  });
}

function toggleProcess(root) {
  const button = find(root, node => node.props?.['data-testid'] === 'process-segment-toggle');
  assert.ok(button, '应提供过程段展开入口');
  button.props.onClick();
}

// 详情回归先显式展开新段；默认折叠与手动状态由下方独立用例验证。
async function mountExpanded(t, answer, props = {}) {
  const root = mount(t, answer, props);
  const whole = find(root, node => node.props?.['data-testid'] === 'whole-process-toggle');
  if (whole && !whole.props['aria-expanded']) whole.props.onClick();
  const seen = new Set();
  const reveal = () => {
    for (const segment of findAll(root, node => node.props?.['data-testid'] === 'process-segment')) {
      const id = segment.props['data-segment-id'];
      if (seen.has(id)) continue;
      seen.add(id);
      const button = find(segment, node => node.props?.['data-testid'] === 'process-segment-toggle');
      if (button && !button.props['aria-expanded']) button.props.onClick();
    }
  };
  reveal();
  const stop = watch(answer, reveal, { deep: true, flush: 'post' });
  t.after(stop);
  await nextTick();
  return root;
}

function streamFixture() {
  const { TurnStreamReducer } = loadChatModule(path.resolve(__dirname, '../src/views/chat/turnStreamReducer.ts'));
  const { AgentToolName } = loadChatModule(path.resolve(__dirname, '../src/utils/toolNames.ts'));
  const messages = reactive([]);
  const reducer = new TurnStreamReducer(() => messages, { sessionId: '7' });
  const event = data => ({ executionId: 'e', timestamp: '', metaData: { sessionId: '7', turnId: '900' }, ...data });
  reducer.consume(event({ type: 'EXECUTION_STARTED' }));
  return { reducer, event, answer: messages[0], AgentToolName };
}

/**
 * ★ 金丝雀：harness 必须**真实加载并渲染**过程区的组件，而不是把它们桩成空壳。
 *
 * <p>harness 的历史缺陷是「白名单未命中的 `.vue` 一律桩成只透传 slots 的空壳」，后果是
 * 断言「找不到节点」，甚至断言数量不变而测试假绿。这条用例显式断言两个只有真实渲染才会
 * 产出的节点，并在同一用例里**把加载器显式桩掉**再跑一次，证明它一旦被桩就立刻变红 ——
 * 金丝雀自己证明自己有效，不依赖人工临时改代码。</p>
 */
test('★ harness 金丝雀：过程区组件真实加载，桩掉即无节点', async t => {
  const canary = message({
    isComplete: false, isThinking: true, content: '', aiMessages: [],
    thoughtSteps: [{ id: 'canary-thought', order: 0, title: '思考', content: '金丝雀思考正文', status: 'running' }],
    toolCalls: [{ id: 'canary-tool', toolName: 'ReadFile', order: 1, status: 'success', args: { path: 'canary.md' } }],
  });
  const hasThinkingBox = root => Boolean(find(root,
    node => String(node.props?.class ?? '').includes('thinking-content')));
  const hasToolRow = root => Boolean(find(root,
    node => node.props?.['data-slot'] === 'process-tool'));

  const root = await mountExpanded(t, canary);
  assert.ok(find(root, node => node.props?.['data-testid'] === 'thought-inline-preview'), '运行中且收起时真实 ProcessDetails 应渲染行内单行流式摘要');
  await expandAllThoughts(root);
  assert.ok(hasThinkingBox(root), '手动展开后真实 ProcessDetails 才会渲染思考贴底框（.thinking-content）');
  assert.ok(hasToolRow(root), '真实 ProcessDetails 才会渲染工具行（data-slot="process-tool"）');
  assert.match(text(root), /金丝雀思考正文/, '思考正文必须真实渲染（MarkdownRenderer 拿到的 content）');

  // 反证：把 ProcessDetails 显式桩掉后，同样的断言必须落空 —— 金丝雀对「被吞成空壳」敏感。
  const stubbedDefinition = loadChatModule(
    path.resolve(__dirname, '../src/components/chat/ChatMessageItem.vue'), false, [/ProcessDetails\.vue$/]).default;
  const stubbed = mountComponent(t, stubbedDefinition, {
    message: message({ isComplete: false, isThinking: true, content: '', aiMessages: [],
      thoughtSteps: [{ id: 'canary-thought', order: 0, title: '思考', content: '金丝雀思考正文', status: 'running' }],
      toolCalls: [{ id: 'canary-tool', toolName: 'ReadFile', order: 1, status: 'success', args: { path: 'canary.md' } }] }),
    isDark: true,
  });
  const stubbedToggle = find(stubbed, node => node.props?.['data-testid'] === 'process-segment-toggle');
  if (stubbedToggle && !stubbedToggle.props['aria-expanded']) stubbedToggle.props.onClick();
  await nextTick();
  assert.equal(hasThinkingBox(stubbed), false, '桩掉 ProcessDetails 后思考框必须消失（金丝雀有效）');
  assert.equal(hasToolRow(stubbed), false, '桩掉 ProcessDetails 后工具行必须消失（金丝雀有效）');
});

test('待决卡片默认展开，新待决到来自动露出，折叠保留草稿', async t => {
  const { AgentToolName } = loadChatModule(path.resolve(__dirname, '../src/utils/toolNames.ts'));
  const answer = message({ aiMessages: [], toolCalls: [
    { id: 'q1', toolName: AgentToolName.RequireChoice, status: 'pending', order: 1, responseId: '101' },
    { id: 'q2', toolName: AgentToolName.RequireChoice, status: 'success', order: 2, responseId: '102' },
  ], promptCards: [
    { id: 'q1', conversationId: '7', type: 'PROMISE', status: 'pending', version: '1', allowedActions: ['ANSWER'],
      content: { kind: 'CHOICE', question: '第一批问题', options: ['会话', '数据库'] } },
    { id: 'plan', type: 'PROMISE', status: 'completed', content: { kind: 'PLAN', title: '计划书', text: '计划详情' } },
    { id: 'q2', conversationId: '7', type: 'PROMISE', status: 'completed', content: { kind: 'CHOICE', question: '第二批问题' },
      rawOutput: { outcome: 'ANSWERED', answer: '权威答案' } },
    { id: 'cmd', type: 'PROMISE', status: 'pending', content: { kind: 'COMMAND', command: 'npm test' } },
    { id: 'unknown', type: 'PROMISE', status: 'completed', content: {} },
  ] });
  const root = mount(t, answer);
  const whole = find(root, node => node.props?.['data-testid'] === 'interaction-cards-toggle');
  const content = find(root, node => node.props?.['data-testid'] === 'interaction-cards-content');
  assert.match(text(whole), /互动卡片.*5 条.*2 条待处理/);
  assert.equal(whole.props['aria-expanded'], true, '待决卡片必须默认展开');
  assert.notEqual(content.style.display, 'none');
  const choice = find(root, node => node.props?.['data-testid'] === 'choice-card-toggle');
  assert.equal(findAll(root, node => node.props?.['data-testid'] === 'choice-card-group').length, 1);
  assert.match(text(choice), /提问.*2 条/);
  assert.equal(choice.props['aria-expanded'], true, '待决分类同样默认展开');
  assert.notEqual(content.style.display, 'none');
  const option = find(root, node => node.props?.role === 'radio');
  option.props.onClick();
  await nextTick();
  assert.equal(option.props['aria-checked'], true);
  choice.props.onClick();
  whole.props.onClick();
  await nextTick();
  answer.promptCards.push({ id: 'new-plan', type: 'PROMISE', status: 'pending', content: { kind: 'PLAN', title: '新计划' } });
  await nextTick();
  assert.equal(whole.props['aria-expanded'], true, '新待决必须重新露出外层入口');
  assert.equal(choice.props['aria-expanded'], false);
  assert.equal(find(root, node => node.props?.['data-testid'] === 'plan-approval-toggle').props['aria-expanded'], true);
  assert.match(text(whole), /6 条.*3 条待处理/);
  choice.props.onClick();
  await nextTick();
  const restoredOption = find(root, node => node.props?.role === 'radio');
  assert.equal(restoredOption.props['aria-checked'], true, '折叠后重开不能丢失作答草稿');
  const reopened = mount(t, answer);
  assert.equal(find(reopened, node => node.props?.['data-testid'] === 'interaction-cards-toggle').props['aria-expanded'], true);
  const empty = mount(t, message({ aiMessages: [], promptCards: [] }));
  assert.equal(Boolean(find(empty, node => node.props?.['data-testid'] === 'interaction-cards-toggle')), false);
});

test('准备中的卡片也优先展开，待决分类排在已决分类之前，全部已决后自动收起', async t => {
  const answer = message({ aiMessages: [], promptCards: [
    { id: 'done', type: 'PROMISE', status: 'completed', content: { kind: 'PLAN', title: '已决计划' } },
    { id: 'preparing', type: 'PROMISE', status: 'preparing', content: { kind: 'COMMAND', command: 'npm test' } },
  ] });
  const root = mount(t, answer);
  const whole = find(root, node => node.props?.['data-testid'] === 'interaction-cards-toggle');
  const command = find(root, node => node.props?.['data-testid'] === 'command-approval-toggle');
  const plan = find(root, node => node.props?.['data-testid'] === 'plan-approval-toggle');
  assert.equal(whole.props['aria-expanded'], true);
  assert.equal(command.props['aria-expanded'], true);
  assert.equal(plan.props['aria-expanded'], false);
  assert.match(text(whole), /1 条待处理/);
  const groups = findAll(root, node => ['command-approval-group', 'plan-approval-group'].includes(node.props?.['data-testid']));
  assert.deepEqual(groups.map(node => node.props['data-testid']), ['command-approval-group', 'plan-approval-group']);
  answer.promptCards[1].status = 'completed';
  await nextTick();
  assert.equal(whole.props['aria-expanded'], false);
  assert.equal(command.props['aria-expanded'], false);
  const reopened = mount(t, answer);
  assert.equal(find(reopened, node => node.props?.['data-testid'] === 'interaction-cards-toggle').props['aria-expanded'], false);
});

test('七条命令全部批准后，执行中的一条不再显示待处理或待确认', async t => {
  const { reducer, event, answer, AgentToolName } = streamFixture();
  t.after(() => reducer.dispose());
  const commandView = (version, status) => ({ sessionId: '7', turnId: '900', viewVersion: '5', status: 'RUNNING',
    blocks: [{ blockId: 'tool:command-0', type: 'TOOL', responseId: '101', order: 2,
      toolCallId: 'command-0', toolName: AgentToolName.ExecuteCommand, status, version }] });
  reducer.consume({ type: 'TURN_SNAPSHOT', sessionId: '7', turnId: '900', viewVersion: '5', view: commandView('1', 'PROMISED') });
  answer.promptCards = Array.from({ length: 7 }, (_, index) => ({
    id: `command-${index}`, conversationId: '7', type: 'PROMISE', version: '1',
    status: index === 0 ? 'pending' : 'completed', allowedActions: index === 0 ? ['APPROVE', 'REJECT'] : [],
    content: { kind: 'COMMAND', command: `echo ${index}` }, rawOutput: index === 0 ? null : { outcome: 'APPROVED' },
  }));
  const root = mount(t, answer);
  const whole = find(root, node => node.props?.['data-testid'] === 'interaction-cards-toggle');
  const group = find(root, node => node.props?.['data-testid'] === 'command-approval-toggle');
  assert.match(text(whole), /7 条.*1 条待处理/);
  assert.match(text(root), /1 项待确认/);

  Object.assign(answer.promptCards[0], { status: 'in_progress', version: '2', allowedActions: [], rawOutput: { outcome: 'APPROVED' } });
  reducer.consume(event({ type: 'EXECUTION_RESUME' }));
  reducer.consume({ type: 'BLOCK_UPSERT', sessionId: '7', turnId: '900', viewVersion: '5', view: commandView('2', 'STARTED') });
  await nextTick();
  assert.equal(whole.props['aria-expanded'], false);
  assert.equal(group.props['aria-expanded'], false);
  assert.doesNotMatch(text(whole), /待处理/);
  assert.doesNotMatch(text(group), /待处理/);
  assert.doesNotMatch(text(root), /待确认/);
  assert.equal(findAll(root, node => node.props?.['data-testid'] === 'command-approval-entry-toggle')
    .filter(node => text(node).includes('已批准')).length, 7);
  const reopened = mount(t, answer);
  assert.equal(find(reopened, node => node.props?.['data-testid'] === 'interaction-cards-toggle').props['aria-expanded'], false);

  answer.promptCards[0].status = 'completed';
  reducer.consume({ type: 'BLOCK_UPSERT', sessionId: '7', turnId: '900', viewVersion: '5', view: commandView('3', 'COMPLETED') });
  await nextTick();
  assert.doesNotMatch(text(root), /待处理|待确认/);
});

test('同批提问保留原题序，待答题置于正确题号，后续响应仍是独立批次', t => {
  const { AgentToolName } = loadChatModule(path.resolve(__dirname, '../src/utils/toolNames.ts'));
  const answer = message({ aiMessages: [], toolCalls: [0, 1, 2].map(index => ({
    id: `q${index}`, toolName: AgentToolName.RequireChoice, status: index === 0 ? 'success' : 'pending', order: index,
    responseId: index < 2 ? '101' : '102',
  })), promptCards: [0, 1, 2].map(index => ({ id: `q${index}`, conversationId: '7', type: 'PROMISE',
    status: index === 0 ? 'completed' : 'pending', version: '2', allowedActions: index === 0 ? [] : ['ANSWER'],
    content: { kind: 'CHOICE', question: `问题 ${index}`, options: ['会话', '数据库'] },
    rawOutput: index === 0 ? { outcome: 'ANSWERED', answer: '会话' } : undefined,
  })) });
  const root = mount(t, answer);
  const batches = findAll(root, node => node.props?.['data-testid'] === 'choice-question-group');
  assert.equal(batches.length, 2);
  assert.match(text(find(batches[0], node => node.props?.role === 'status')), /2 \/ 2/);
  assert.match(text(find(batches[0], node => node.props?.['data-testid'] === 'choice-question')), /问题 1/);
  assert.match(text(find(batches[1], node => node.props?.['data-testid'] === 'choice-question')), /问题 2/);
});

test('一次发多张互动卡片且后面的卡片先返回时，全部落位后自动定位到第一张未决策卡片', async t => {
  const { AgentToolName } = loadChatModule(path.resolve(__dirname, '../src/utils/toolNames.ts'));
  const answer = message({
    aiMessages: [],
    toolCalls: [0, 1, 2].map(index => ({
      id: `q${index}`, toolName: AgentToolName.RequireChoice, status: 'pending', order: 2 + index, responseId: '101',
    })),
    promptCards: [{
      id: 'q1', conversationId: '7', type: 'PROMISE', status: 'pending', version: '2', allowedActions: ['ANSWER'],
      content: { kind: 'CHOICE', question: '问题 1', options: ['A', 'B'] },
    }],
  });
  const root = mount(t, answer);
  const group = () => find(root, node => node.props?.['data-testid'] === 'choice-question-group');
  assert.match(text(find(group(), node => node.props?.['data-testid'] === 'choice-question')), /问题 1/);

  answer.promptCards.push(
    {
      id: 'q0', conversationId: '7', type: 'PROMISE', status: 'pending', version: '2', allowedActions: ['ANSWER'],
      content: { kind: 'CHOICE', question: '问题 0', options: ['A', 'B'] },
    },
    {
      id: 'q2', conversationId: '7', type: 'PROMISE', status: 'pending', version: '2', allowedActions: ['ANSWER'],
      content: { kind: 'CHOICE', question: '问题 2', options: ['A', 'B'] },
    }
  );
  await nextTick();
  assert.match(text(find(group(), node => node.props?.role === 'status')), /1 \/ 3/);
  assert.match(text(find(group(), node => node.props?.['data-testid'] === 'choice-question')), /问题 0/);

  Object.assign(answer.promptCards.find(c => c.id === 'q0'), {
    status: 'completed', version: '3', allowedActions: [], rawOutput: { outcome: 'ANSWERED', answer: 'A' },
  });
  await nextTick();
  assert.match(text(find(group(), node => node.props?.role === 'status')), /2 \/ 3/);
  assert.match(text(find(group(), node => node.props?.['data-testid'] === 'choice-question')), /问题 1/);
});

test('已决提问收成摘要，展开可回看答案，关闭和重进均保留摘要入口', async t => {
  const { AgentToolName } = loadChatModule(path.resolve(__dirname, '../src/utils/toolNames.ts'));
  const answer = message({ aiMessages: [], toolCalls: [0, 1].map(index => ({
    id: `q${index}`, toolName: AgentToolName.RequireChoice, status: 'success', order: index,
    responseId: String(100 + index),
  })), promptCards: [0, 1].map(index => ({
    id: `q${index}`, conversationId: '7', type: 'PROMISE', status: 'completed', version: '2', allowedActions: [],
    content: { kind: 'CHOICE', question: `问题 ${index}：选择存储方式？`, options: ['会话', '数据库'] },
    rawOutput: { outcome: 'ANSWERED', answer: `权威答案 ${index}` },
  })) });
  const root = mount(t, answer);
  const summaries = findAll(root, node => node.props?.['data-testid'] === 'choice-summary-toggle');
  assert.equal(summaries.length, 2);
  assert.ok(summaries.every(node => node.props['aria-expanded'] === false));
  assert.equal(findAll(root, node => node.props?.['data-testid'] === 'choice-question-group').length, 0);
  assert.match(text(summaries[0]), /问题 0.*已答复/);
  summaries[0].props.onClick();
  await nextTick();
  assert.equal(findAll(root, node => node.props?.['data-testid'] === 'choice-question-group').length, 1);
  assert.match(text(root), /权威答案 0/);
  find(root, node => node.props?.['data-testid'] === 'choice-collapse').props.onClick();
  await nextTick();
  assert.equal(summaries[0].props['aria-expanded'], false);
  assert.equal(findAll(root, node => node.props?.['data-testid'] === 'choice-summary-toggle').length, 2);
  const reopened = mount(t, answer);
  assert.equal(findAll(reopened, node => node.props?.['data-testid'] === 'choice-question-group').length, 0);
});

test('问题尚未收齐或仍有待答时保留作答卡，全部已决后自动收成组摘要', async t => {
  const component = loadChatModule(path.resolve(__dirname, '../src/components/chat/ChoiceQuestionGroup.vue')).default;
  const entries = reactive([{ id: 'q1', card: { toolCallId: 'q1', conversationId: '7', kind: 'CHOICE',
    title: '', content: '第一问', status: 'completed', pending: false, outcome: 'ANSWERED', answer: '会话' } }]);
  const root = mountComponent(t, component, { entries, responseId: '101', expectedCount: 2, isDark: true });
  const resolveSummary = () => find(root, node => node.props?.['data-testid'] === 'choice-summary-toggle');
  assert.equal(Boolean(resolveSummary()), false, '缺题不能误判为全部结束');
  entries.push({ id: 'q2', card: { toolCallId: 'q2', conversationId: '7', kind: 'CHOICE', title: '',
    content: '第二问', status: 'pending', pending: true, version: '1', allowedActions: ['ANSWER'] } });
  await nextTick();
  assert.equal(Boolean(resolveSummary()), false, '仍待回答时不得收起入口');
  entries[1].card.status = 'completed';
  entries[1].card.pending = false;
  entries[1].card.outcome = 'ANSWERED';
  entries[1].card.answer = '数据库';
  await nextTick();
  assert.equal(resolveSummary().props['aria-expanded'], false);
  assert.match(text(resolveSummary()), /2 个问题/);
  resolveSummary().props.onClick();
  await nextTick();
  assert.ok(find(root, node => node.props?.['data-testid'] === 'choice-question-group'));
});

test('计划按组收敛，新待审批自动展开置顶且命令保留独立组', async t => {
  const answer = message({ aiMessages: [], promptCards: [
    ...[0, 1].map(index => ({ id: `p${index}`, conversationId: '7', type: 'PROMISE', status: 'completed',
      content: { kind: 'PLAN', title: `计划 ${index}`, text: `计划正文 ${index}` }, rawOutput: { outcome: 'APPROVED' } })),
    { id: 'cmd', conversationId: '7', type: 'PROMISE', status: 'completed', content: { kind: 'COMMAND', command: 'npm test' } },
  ] });
  const root = mount(t, answer);
  const planToggle = find(root, node => node.props?.['data-testid'] === 'plan-approval-toggle');
  assert.ok(planToggle);
  assert.match(text(planToggle), /计划审批.*2 条/);
  assert.equal(planToggle.props['aria-expanded'], false);
  assert.equal(findAll(root, node => node.props?.['data-testid'] === 'command-approval-group').length, 1);
  planToggle.props.onClick();
  await nextTick();
  const entries = findAll(root, node => node.props?.['data-testid'] === 'plan-approval-entry-toggle');
  assert.equal(entries.length, 2);
  assert.ok(entries.every(node => node.props['aria-expanded'] === false));
  entries[0].props.onClick();
  await nextTick();
  assert.equal(findAll(root, node => node.tag === 'prompt-card').length, 1);
  planToggle.props.onClick();
  await nextTick();
  answer.promptCards.push({ id: 'p2', conversationId: '7', type: 'PROMISE', status: 'pending', version: '3',
    allowedActions: ['APPROVE', 'REJECT'], content: { kind: 'PLAN', title: '新计划', text: '新计划正文' } });
  await nextTick();
  assert.equal(planToggle.props['aria-expanded'], true, '新增待决计划必须自动展开');
  const list = find(root, node => node.props?.['data-testid'] === 'plan-approval-list');
  const first = find(list, node => node.props?.['data-approval-id']);
  assert.equal(first.props['data-approval-id'], 'p2');
  assert.ok(find(first, node => node.tag === 'prompt-card'));
});

test('整轮过程可折叠：历史默认收起，文本与分段一起隐藏，审批和最终正文保留', async t => {
  const { AgentToolName } = loadChatModule(path.resolve(__dirname, '../src/utils/toolNames.ts'));
  const answer = message({
    thoughtSteps: [{ id: 's1', title: '思考', content: '内部推理', order: 0, status: 'success' }],
    toolCalls: [{ id: 'c1', toolName: AgentToolName.ReadFile, order: 2, status: 'failed', args: { path: 'a.md' } }],
    aiMessages: [{ id: 't1', text: '先检查配置', order: 1 }, { id: 't2', text: '再确认结果', order: 3 }],
    promptCards: [{ id: 'approval', type: 'PROMISE', status: 'pending', content: { kind: 'COMMAND' } }],
  });
  const root = mount(t, answer);
  const whole = find(root, node => node.props?.['data-testid'] === 'whole-process-toggle');
  assert.ok(whole, '整轮必须有独立于分段的折叠入口');
  const content = () => find(root, node => node.props?.['data-testid'] === 'whole-process-content');
  assert.equal(whole.props['aria-expanded'], false);
  assert.equal(content().style.display, 'none');
  assert.equal(findAll(root, node => node.tag === 'markdown' && node.props.processText).length, 0);
  assert.equal(text(whole), '执行过程', '失败无需在整轮入口额外显示');
  assert.ok(find(root, node => node.tag === 'prompt-card'));
  assert.match(text(root), /最终正文/);
  whole.props.onClick();
  await nextTick();
  assert.notEqual(content().style.display, 'none');
  assert.equal(findAll(root, node => node.tag === 'markdown' && node.props.processText).length, 2);
  const segment = find(root, node => node.props?.['data-testid'] === 'process-segment-toggle');
  segment.props.onClick();
  await nextTick();
  assert.equal(findAll(root, node => node.props?.['data-testid'] === 'process-segment-details').length, 1);
  whole.props.onClick();
  await nextTick();
  assert.equal(content().style.display, 'none');
  // 手动收起走过渡动画：子树必须挂载到 CollapseTransition 的 after-leave，否则收起首帧内容先消失、
  // 容器高度再缩到 0（高度瞬塌）。harness 里的 Transition / CollapseTransition 是桩，after-leave
  // 不会触发，所以这里只能钉住「首帧不得同步卸载」这一半契约。
  assert.equal(findAll(root, node => node.props?.['data-testid'] === 'process-segment-details').length, 1,
    '手动收起首帧不得同步卸载过程细节');
  assert.equal(findAll(root, node => node.tag === 'markdown' && node.props.processText).length, 2,
    '手动收起首帧过程文本保持挂载');
  whole.props.onClick();
  await nextTick();
  assert.equal(segment.props['aria-expanded'], true, '整轮重新展开时保留分段的手动选择');
  assert.equal(findAll(root, node => node.props?.['data-testid'] === 'process-segment-details').length, 1);
});

test('整轮默认跟随执行阶段，正文到达前不显示总收束栏，用户手动选择不被流式增长和终态覆盖', async t => {
  const answer = message({ content: '', isComplete: false, isThinking: true, aiMessages: [],
    thoughtSteps: [{ id: 's1', title: '思考', content: '推理', order: 0, status: 'running' }] });
  const root = mount(t, answer);
  const resolveWhole = () => find(root, node => node.props?.['data-testid'] === 'whole-process-toggle');
  const resolveContent = () => find(root, node => node.props?.['data-testid'] === 'whole-process-content');
  assert.equal(resolveWhole(), undefined, '正文尚未到达前不显示执行过程总收束栏');
  assert.notEqual(resolveContent().style.display, 'none', '无总收束栏时过程内容直接展开');
  answer.content = '最终正文';
  await nextTick();
  const whole = resolveWhole();
  assert.ok(whole, '正文到达后显示执行过程总收束栏');
  assert.equal(whole.props['aria-expanded'], true);
  whole.props.onClick();
  await nextTick();
  answer.thoughtSteps[0].content += '继续增长';
  await nextTick();
  assert.equal(whole.props['aria-expanded'], false);
  answer.isThinking = false;
  answer.isComplete = true;
  await nextTick();
  assert.equal(whole.props['aria-expanded'], false);
  whole.props.onClick();
  await nextTick();
  assert.equal(whole.props['aria-expanded'], true);
  const untouched = message({ content: '', isComplete: false, isThinking: true,
    thoughtSteps: [{ id: 's2', title: '思考', content: '推理', order: 0, status: 'running' }] });
  const second = mount(t, untouched);
  const resolveAuto = () => find(second, node => node.props?.['data-testid'] === 'whole-process-toggle');
  const secondContent = () => find(second, node => node.props?.['data-testid'] === 'whole-process-content');
  assert.equal(resolveAuto(), undefined, '正文到达前不显示总收束栏');
  assert.notEqual(secondContent().style.display, 'none');
  untouched.isThinking = false;
  untouched.isComplete = true;
  await nextTick();
  assert.ok(resolveAuto(), '一切执行终态即使无正文也必须显示总收束栏并支持收束');
  assert.equal(resolveAuto().props['aria-expanded'], false, '执行终态默认自动收起整轮过程');
  assert.equal(secondContent().style.display, 'none', '收起后过程内容折叠隐藏');
  resolveAuto().props.onClick();
  await nextTick();
  assert.equal(resolveAuto().props['aria-expanded'], true, '点击收束栏后展开过程内容');
  assert.notEqual(secondContent().style.display, 'none', '展开后过程内容可见');
  resolveAuto().props.onClick();
  await nextTick();
  assert.equal(resolveAuto().props['aria-expanded'], false, '再次点击重新收束');
  assert.equal(secondContent().style.display, 'none', '再次收束后内容隐藏');
  untouched.content = '最终正文';
  await nextTick();
  assert.ok(resolveAuto(), '正文到达后继续保持总收束栏');
  assert.equal(resolveAuto().props['aria-expanded'], false, '终态正文到达后依然保持收束状态');
  const imageOnly = message({ content: '', responseImageUrls: ['https://example.com/1.png'], isComplete: true, isThinking: false,
    thoughtSteps: [{ id: 's3', title: '思考', content: '生成图片', order: 0, status: 'success' }] });
  const imageRoot = mount(t, imageOnly);
  const imageWhole = find(imageRoot, node => node.props?.['data-testid'] === 'whole-process-toggle');
  assert.ok(imageWhole, '纯图片正文同样显示执行过程总收束栏');
  assert.equal(imageWhole.props['aria-expanded'], false);
});

test('bug修复：一切执行终态均显示最外层收束框并支持收束（无正文的失败、取消与完成）', async t => {
  const { AgentToolName } = loadChatModule(path.resolve(__dirname, '../src/utils/toolNames.ts'));
  // 1. 无正文失败终态（对应用户截图场景：多类操作/工具调用后失败）
  const failedAnswer = message({
    content: '',
    failed: true,
    isComplete: true,
    isThinking: false,
    toolCalls: [
      { id: 't1', toolName: AgentToolName.ExecuteCommand, status: 'failed', query: '{"command":"./gradlew test"}' },
      { id: 't2', toolName: AgentToolName.WriteFile, status: 'success', args: { path: 'SampleCapability.kt' } }
    ]
  });
  const failedRoot = mount(t, failedAnswer);
  const failedToggle = find(failedRoot, node => node.props?.['data-testid'] === 'whole-process-toggle');
  const failedContent = find(failedRoot, node => node.props?.['data-testid'] === 'whole-process-content');
  assert.ok(failedToggle, '无正文失败终态必须显示最外层收束框');
  assert.equal(failedToggle.props['aria-expanded'], false, '失败终态默认收束');
  assert.equal(failedContent.style.display, 'none', '过程内容折叠隐藏');
  failedToggle.props.onClick();
  await nextTick();
  assert.equal(failedToggle.props['aria-expanded'], true, '点击后展开');
  assert.notEqual(failedContent.style.display, 'none', '展开后过程内容可见');

  // 2. 无正文取消终态
  const cancelledAnswer = message({
    content: '',
    cancelled: true,
    isComplete: true,
    isThinking: false,
    thoughtSteps: [{ id: 's1', title: '思考', content: '被中止的思考', order: 0, status: 'success' }]
  });
  const cancelledRoot = mount(t, cancelledAnswer);
  const cancelledToggle = find(cancelledRoot, node => node.props?.['data-testid'] === 'whole-process-toggle');
  assert.ok(cancelledToggle, '无正文取消终态必须显示最外层收束框');
  assert.equal(cancelledToggle.props['aria-expanded'], false, '取消终态默认收束');

  // 3. 轮次状态为 FAILED / CANCELLED / COMPLETED
  for (const status of ['FAILED', 'CANCELLED', 'COMPLETED']) {
    const turnAnswer = message({
      content: '',
      isComplete: true,
      isThinking: false,
      thoughtSteps: [{ id: 'turn-s', title: '思考', content: '轮次内容', order: 0, status: 'success' }]
    });
    const root = mount(t, turnAnswer, { turn: { status } });
    const toggle = find(root, node => node.props?.['data-testid'] === 'whole-process-toggle');
    assert.ok(toggle, `${status} 轮次终态无正文也必须显示最外层收束框`);
    assert.equal(toggle.props['aria-expanded'], false, `${status} 轮次终态默认收束`);
  }
});

test('切入未结束会话时展开整轮过程，挂起与等待审批也直接显示过程文本', t => {
  const { aggregateRecordsByIdentity } = loadChatModule(path.resolve(__dirname, '../src/utils/session.ts'));
  const { AgentToolName } = loadChatModule(path.resolve(__dirname, '../src/utils/toolNames.ts'));
  for (const status of ['ACCEPTED', 'RUNNING', 'WAITING', 'COMPLETED', 'FAILED', 'CANCELLED']) {
    for (const withTurn of [false, true]) {
      const active = ['ACCEPTED', 'RUNNING', 'WAITING'].includes(status);
      const [answer] = aggregateRecordsByIdentity('7', { '900': {
        sessionId: '7', turnId: '900', status, viewVersion: '1', blocks: [
          { blockId: 'text:101', responseId: '101', order: 1, type: 'TEXT', status: 'COMPLETE',
            isBody: false, text: '已检查配置，正在准备下一步' },
          { blockId: 'tool:approval', responseId: '102', order: 2, type: 'TOOL', status: 'PROMISED',
            toolCallId: 'approval', toolName: AgentToolName.ExecuteCommand, arguments: '{"command":"npm test"}' },
          ...(!active ? [{ blockId: 'text:103', responseId: '103', order: 3, type: 'TEXT', status: 'COMPLETE',
            isBody: true, text: '最终正文' }] : []),
        ],
      } });
      const root = mount(t, reactive(answer), withTurn ? { turn: { status } } : {});
      const whole = find(root, node => node.props?.['data-testid'] === 'whole-process-toggle');
      const content = find(root, node => node.props?.['data-testid'] === 'whole-process-content');
      const context = `${status}, withTurn=${withTurn}`;
      if (active) {
        assert.equal(whole, undefined, `${context}: 正文未到前不显示总收束栏`);
      } else {
        assert.equal(whole.props['aria-expanded'], false, context);
      }
      assert.equal(content.style.display === 'none', !active, context);
      assert.equal(findAll(root, node => node.tag === 'markdown' && node.props.processText).length,
        active ? 1 : 0, context);
      if (status === 'WAITING') {
        assert.match(text(root), /已检查配置，正在准备下一步/);
        const segment = find(root, node => node.props?.['data-testid'] === 'process-segment');
        assert.equal(segment.props['data-process-mode'], 'live', '挂起未结束，不能提前生成历史摘要');
      }
    }
  }
});

test('整轮过程在挂起和恢复间保持展开，手动折叠后仍尊重用户选择', async t => {
  for (const withTurn of [false, true]) {
    const answer = message({ content: '', isComplete: false, isThinking: true });
    const turn = reactive({ status: 'RUNNING' });
    const root = mount(t, answer, withTurn ? { turn } : {});
    const resolveWhole = () => find(root, node => node.props?.['data-testid'] === 'whole-process-toggle');
    const content = () => find(root, node => node.props?.['data-testid'] === 'whole-process-content');
    assert.equal(resolveWhole(), undefined, '正文未到时不显示总收束栏');
    assert.notEqual(content().style.display, 'none');

    answer.isThinking = false;
    answer.isSuspended = true;
    turn.status = 'WAITING';
    await nextTick();
    assert.equal(resolveWhole(), undefined);
    assert.notEqual(content().style.display, 'none', '挂起不能把正在阅读的过程收起来');

    answer.content = '最终正文';
    await nextTick();
    const whole = resolveWhole();
    assert.ok(whole, '正文到达后出现总收束栏');
    assert.equal(whole.props['aria-expanded'], true, '挂起期间正文已在时默认仍保持展开');
    whole.props.onClick();
    await nextTick();
    answer.aiMessages[0].text += '补充说明';
    answer.isSuspended = false;
    answer.isThinking = true;
    turn.status = 'RUNNING';
    await nextTick();
    assert.equal(whole.props['aria-expanded'], false, '恢复执行不能覆盖手动折叠');
  }
});

test('文本边界不能提前替换实时过程，所有工具收尾后才生成摘要', async t => {
  const { reducer, event, answer, AgentToolName } = streamFixture();
  t.after(() => reducer.dispose());
  reducer.consume(event({ type: 'AI_MESSAGE', responseId: '101', order: 1, text: '开始核验', isBody: false }));
  reducer.consume(event({ type: 'TOOL_CALL', requestId: 'long-command', responseId: '102', order: 1,
    toolName: AgentToolName.ExecuteCommand, args: '{"command":"npm test","intention":"长任务核验"}' }));
  reducer.consume(event({ type: 'TOOL_CALL', requestId: 'read', responseId: '102', order: 2,
    toolName: AgentToolName.ReadFile, args: '{"path":"ApplicationContextAssemblyTest.java"}' }));
  reducer.consume(event({ type: 'TOOL_COMPLETED', requestId: 'read', responseId: '102', order: 2,
    toolName: AgentToolName.ReadFile, resultStatus: 'COMPLETED', output: '文件内容' }));
  reducer.consume(event({ type: 'AI_MESSAGE', responseId: '103', order: 1, text: '继续等待长任务', isBody: false }));
  const turn = reactive({ status: 'RUNNING' });
  const root = mount(t, answer, { turn });
  const segment = find(root, node => node.props?.['data-testid'] === 'process-segment');
  assert.equal(segment.props['data-process-mode'], 'live');
  // 运行态摘要行永远存在，但文案是「最新一步」，不是工具集合概览。
  const title = find(segment, node => node.props?.['data-testid'] === 'process-segment-title');
  assert.ok(title, '运行中的过程也必须有一行摘要标题');
  assert.equal(text(title), '读取文件', '运行中标题取最新一步的工具名');
  // 细节默认折叠，用户点标题行才展开 —— 运行命令仍保留自己的动态渲染位置。
  assert.equal(Boolean(find(segment, node => node.props?.['data-testid'] === 'process-segment-details')), false,
    '运行态细节默认折叠，不再直接铺满');
  const toggle = find(segment, node => node.props?.['data-testid'] === 'process-segment-toggle');
  toggle.props.onClick();
  await nextTick();
  const command = find(segment, node => node.tag === 'button' && text(node) === '长任务核验');
  assert.ok(command, '运行命令必须保留自己的动态渲染位置');
  command.props.onClick({ stopPropagation() {} });
  await nextTick();
  assert.match(text(segment), /正在执行中/);
  // 收回折叠选择，后面验证摘要行默认收起。
  toggle.props.onClick();
  await nextTick();
  answer.isSuspended = true;
  turn.status = 'WAITING';
  await nextTick();
  assert.equal(segment.props['data-process-mode'], 'live', '暂停不能被当作整段已结束');
  answer.isSuspended = false;
  turn.status = 'RUNNING';
  reducer.consume(event({ type: 'TOOL_COMPLETED', requestId: 'long-command', responseId: '102', order: 1,
    toolName: AgentToolName.ExecuteCommand, resultStatus: 'COMPLETED', output: '核验通过' }));
  await nextTick();
  assert.equal(segment.props['data-process-mode'], 'summary');
  assert.equal(text(find(segment, node => node.props?.['data-testid'] === 'process-segment-title')), '执行命令、读取文件');
  assert.equal(findAll(root, node => node.props?.['data-testid'] === 'process-segment-details').length, 0);
});

test('尾段仍可增长时继续渲染过程，后续文本到达才生成已完成段摘要', async t => {
  const { AgentToolName } = loadChatModule(path.resolve(__dirname, '../src/utils/toolNames.ts'));
  const answer = message({ content: '', isComplete: false, isThinking: false, aiMessages: [],
    toolCalls: [{ id: 'done', toolName: AgentToolName.ReadFile, order: 1, status: 'success', args: { path: 'a.md' } }] });
  const root = mount(t, answer);
  const segment = find(root, node => node.props?.['data-testid'] === 'process-segment');
  const toggle = () => find(segment, node => node.props?.['data-testid'] === 'process-segment-toggle');
  assert.equal(segment.props['data-process-mode'], 'live');
  assert.ok(toggle(), '运行态也必须有摘要行，不再整行消失');
  assert.match(text(toggle()), /a\.md/, '实时摘要展示最新一步的目标');
  assert.equal(findAll(root, node => node.props?.['data-testid'] === 'process-segment-details').length, 0,
    '细节默认折叠');
  answer.aiMessages.push({ id: 'after', order: 2, text: '本段已完成' });
  await nextTick();
  assert.equal(segment.props['data-process-mode'], 'summary');
  const header = toggle();
  assert.equal(header.props['aria-expanded'], false, '摘要默认折叠，不改变展开策略');
  answer.toolCalls[0].status = 'calling';
  await nextTick();
  assert.equal(segment.props['data-process-mode'], 'live', '迟到的未完成事实必须恢复实时位置');
  assert.ok(toggle(), '恢复实时位置后摘要行仍在');
  assert.equal(findAll(root, node => node.props?.['data-testid'] === 'process-segment-details').length, 0);
});

test('委派工具成功不等于过程结束，协作任务运行和挂起时仍保留实时位置', async t => {
  const { AgentToolName } = loadChatModule(path.resolve(__dirname, '../src/utils/toolNames.ts'));
  const subSessions = reactive([{ id: '88', agentId: '5', agentName: '工程师', runStatus: 'RUNNING' }]);
  const answer = message({ content: '', isComplete: false, aiMessages: [{ id: 'after', order: 1, text: '继续等待交付' }],
    toolCalls: [{ id: 'delegate', toolName: AgentToolName.CallSubAgent, order: 0, status: 'success', subSessionId: '88',
      query: '{"agentId":"5","runtime_mode":"async"}' }] });
  const root = mount(t, answer, { subSessions });
  const segment = find(root, node => node.props?.['data-testid'] === 'process-segment');
  assert.equal(segment.props['data-process-mode'], 'live');
  subSessions[0].runStatus = 'SUSPENDED';
  await nextTick();
  assert.equal(segment.props['data-process-mode'], 'live');
  subSessions[0].runStatus = 'IDLE';
  subSessions[0].lastOutcome = 'COMPLETED';
  await nextTick();
  assert.equal(segment.props['data-process-mode'], 'summary');
});

test('分段呈现：摘要行两段都在，运行段展示最新一步，收尾段展示整段概览，细节默认折叠', async t => {
  const { AgentToolName } = loadChatModule(path.resolve(__dirname, '../src/utils/toolNames.ts'));
  const answer = message({ isComplete: false, isThinking: true, content: '',
    thoughtSteps: [{ id: 's1', order: 0, title: '思考', content: '详情正文', status: 'running' }],
    aiMessages: [{ id: 't1', text: '开始修改', order: 1 }, { id: 't2', text: '继续检查', order: 3 }],
    toolCalls: [{ id: 'c1', toolName: AgentToolName.EditFile, order: 2, status: 'success', args: { path: 'C:\\project\\mcp.json' } }] });
  const root = mount(t, answer);
  const headers = findAll(root, node => node.props?.['data-testid'] === 'process-segment-toggle');
  assert.equal(headers.length, 2, '两段过程各有一行摘要，运行段不再只剩裸细节');
  assert.deepEqual(headers.map(node => node.props['aria-expanded']), [false, false], '摘要行默认折叠');
  assert.equal(findAll(root, node => node.props?.['data-testid'] === 'process-segment-details').length, 0,
    '折叠态不渲染细节');
  assert.equal(findAll(root, node => node.tag === 'markdown' && node.props.thinkingText).length, 0);
  assert.match(text(root), /开始修改/);
  assert.match(text(root), /继续检查/);
  // 第一段思考仍在跑 → live；第二段已收尾且无未完成步骤 → summary。
  assert.deepEqual(findAll(root, node => node.props?.['data-testid'] === 'process-segment')
    .map(node => node.props['data-process-mode']), ['live', 'summary']);
  assert.match(text(headers[0]), /详情正文/, '运行段展示最新一步正文');
  assert.match(text(headers[1]), /编辑文件.*mcp\.json/);
  assert.doesNotMatch(text(root), /C:\\project/);
  headers[0].props.onClick();
  await nextTick();
  assert.equal(headers[0].props['aria-expanded'], true);
  assert.equal(findAll(root, node => node.props?.['data-testid'] === 'process-segment-details').length, 1);
  assert.equal(findAll(root, node => node.tag === 'markdown' && node.props.thinkingText).length, 0,
    '展开段不等于展开思考：运行中的思考默认收起');
  const thoughtToggle = find(root, node => node.props?.['data-testid'] === 'thought-step-toggle');
  thoughtToggle.props.onClick();
  await nextTick();
  assert.equal(findAll(root, node => node.tag === 'markdown' && node.props.thinkingText).length, 1,
    '手动展开思考后才渲染细节正文');
});

/**
 * 纯思考段（段内没有任何工具）在实时态下标题必须回落到「思考」类文案。
 *
 * <p>锁两件事：其一 live 标题取「最新一步」的工具名，段内无工具时必须回落到类别名 ——
 * 回落成空串时摘要行就只剩一个箭头，正是本次要修的「摘要行不可用」；其二 `previewIsText`
 * 排版必须由 `v-if="preview"` 兜住 —— 空白思考正文不得渲染出撑宽 / 撑高的空预览槽，
 * 但标题仍然要在。</p>
 */
test('实时纯思考段：标题回落「深度思考」，空预览不渲染预览槽', async t => {
  const answer = message({ isComplete: false, isThinking: true, content: '', aiMessages: [],
    thoughtSteps: [{ id: 'th1', order: 0, title: '思考', content: '   \n  ', status: 'running' }] });
  const root = mount(t, answer);
  const segment = find(root, node => node.props?.['data-testid'] === 'process-segment');
  assert.ok(segment, '只有思考也必须有一段过程段，摘要行才有落点');
  assert.equal(segment.props['data-process-mode'], 'live', '段未收尾且整轮进行中，必须实时一步');
  const title = () => find(segment, node => node.props?.['data-testid'] === 'process-segment-title');
  assert.equal(text(title()), '深度思考', '无工具的实时段标题必须是「深度思考」，不能是空串');
  assert.equal(findAll(segment, node => node.props?.['data-testid'] === 'process-segment-preview').length, 0,
    '预览为空时不渲染预览槽，摘要行不得被空槽撑宽（也不会塌成只剩箭头）');
  assert.ok(find(segment, node => node.props?.['data-testid'] === 'process-segment-toggle'),
    '摘要行永远存在');
  assert.equal(findAll(root, node => node.props?.['data-testid'] === 'process-segment-details').length, 0,
    '折叠态不渲染细节');
  // 思考正文长出内容后，预览回到 text 排版并与标题并存。
  answer.thoughtSteps[0].content = '正在核对配置';
  await nextTick();
  assert.equal(text(title()), '深度思考', '预览到位后标题仍是最新一步的类别名');
  assert.match(text(find(segment, node => node.props?.['data-testid'] === 'process-segment-preview')),
    /正在核对配置/, '实时预览取最新一步正文');
});

test('实时过程：思考持续追加，迟到工具收尾不替换动态节点，后续工具即时呈现', async t => {
  const { reducer, event, answer, AgentToolName } = streamFixture();
  reducer.consume(event({ type: 'TOOL_CALL', requestId: 'old', responseId: '101', order: 2,
    toolName: AgentToolName.ReadFile, args: '{"path":"old.md"}' }));
  reducer.consume(event({ type: 'PARTIAL_THINKING', responseId: '102', order: 0, offset: 0,
    content: '不应保留的开头' + '推理'.repeat(200) + '最新尾部' }));
  const root = await mountExpanded(t, answer);
  await expandAllThoughts(root);
  const thinking = resolveThinkingBox(root, '最新尾部');
  assert.ok(thinking, '手动展开思考后运行中的思考框可见');
  const segment = find(root, node => node.props?.['data-testid'] === 'process-segment');
  assert.equal(segment.props['data-process-mode'], 'live');
  assert.ok(find(root, node => node.props?.['data-testid'] === 'process-segment-title'),
    '运行态也必须渲染摘要标题');
  assert.equal(findAll(root, node => node.props?.['data-testid'] === 'process-segment-details').length, 1);
  reducer.consume(event({ type: 'TOOL_COMPLETED', requestId: 'old', responseId: '101', order: 2,
    toolName: AgentToolName.ReadFile, resultStatus: 'COMPLETED', output: '旧收尾' }));
  await nextTick();
  assert.equal(resolveThinkingBox(root, '最新尾部'), thinking);
  const current = answer.thoughtSteps.find(step => step.id === 'thinking:102');
  reducer.consume(event({ type: 'PARTIAL_THINKING', responseId: '102', order: 0, offset: current.content.length,
    content: '继续实时追加' }));
  await nextTick();
  assert.match(text(thinking), /继续实时追加/);
  reducer.consume(event({ type: 'TOOL_CALL', requestId: 'new', responseId: '102', order: 2,
    toolName: AgentToolName.SearchWiki, args: '{}' }));
  await nextTick();
  assert.match(text(root), /检索记忆/);
  reducer.dispose();
});

test('摘要的手动展开按段身份保留，历史替换和终态不会自动折叠，新段仍默认收起', async t => {
  const answer = message({ content: '', isComplete: true, isThinking: false, aiMessages: [],
    thoughtSteps: [{ id: 's1', title: '思考', content: '初始内容', order: 0, status: 'success' }] });
  const root = mount(t, answer);
  const header = find(root, node => node.props?.['data-testid'] === 'process-segment-toggle');
  header.props.onClick();
  await nextTick();
  answer.thoughtSteps = [{ ...answer.thoughtSteps[0], content: '历史与实时补齐后的内容' }];
  await nextTick();
  assert.equal(find(root, node => node.props?.['data-testid'] === 'process-segment-toggle'), header);
  assert.equal(header.props['aria-expanded'], true);
  answer.isThinking = false;
  answer.isComplete = true;
  await nextTick();
  assert.equal(header.props['aria-expanded'], true);
  answer.aiMessages = [{ id: 't1', text: '下一步', order: 1 }];
  answer.thoughtSteps.push({ id: 's2', title: '思考', content: '下一段', order: 2, status: 'running' });
  await nextTick();
  const headers = findAll(root, node => node.props?.['data-testid'] === 'process-segment-toggle');
  assert.deepEqual(headers.map(node => node.props['aria-expanded']), [true, false]);
});

test('历史摘要使用原操作名和目标，待确认与未知状态保留，失败不额外计数', async t => {
  const { AgentToolName } = loadChatModule(path.resolve(__dirname, '../src/utils/toolNames.ts'));
  const answer = message({ aiMessages: [], toolCalls: [
    { id: 'read', toolName: AgentToolName.ReadFile, order: 0, status: 'failed', args: { path: '/repo/mcp.json' } },
    { id: 'edit', toolName: AgentToolName.EditFile, order: 1, status: 'pending', args: { path: '/repo/mcp.json' } },
    { id: 'run', toolName: AgentToolName.ExecuteCommand, order: 2, status: 'unknown' },
  ], promptCards: [{ id: 'approval', type: 'PROMISE', status: 'pending', content: { kind: 'COMMAND' } }] });
  const root = mount(t, answer);
  const header = () => find(root, node => node.props?.['data-testid'] === 'process-segment-toggle');
  const title = () => find(root, node => node.props?.['data-testid'] === 'process-segment-title');
  assert.equal(text(title()), '读取文件、编辑文件、执行命令');
  assert.equal(text(find(root, node => node.props?.['data-testid'] === 'process-segment-status')), '1 项待确认、1 项状态未知');
  assert.equal(answer.toolCalls[0].status, 'failed', '工具自身的失败状态保留');
  assert.ok(find(root, node => node.tag === 'prompt-card'), '审批卡片不进入过程折叠');
  assert.equal(header().props['aria-expanded'], false);
  answer.toolCalls.push({ id: 'search', toolName: AgentToolName.SearchWiki, order: 3, status: 'success' });
  await nextTick();
  assert.equal(text(title()), '读取文件、编辑文件、执行命令等 4 类操作');
  assert.equal(text(find(root, node => node.props?.['data-testid'] === 'process-segment-preview')), 'mcp.json');
});

test('历史计划书：真实计划卡片显示标题与摘要，完整正文经预览入口交出', t => {
  const load = filename => loadChatModule(path.resolve(__dirname, filename), true);
  const { AgentToolName } = load('../src/utils/toolNames.ts');
  const { aggregateRecordsByIdentity } = load('../src/utils/session.ts');
  const { attachPromptCards } = load('../src/utils/toolCallCard.ts');
  const body = '## 目标\n\n核验真实产物。\n\n## 任务\n\n新增统计能力并独立验收。';
  const callId = 'call-render-plan';
  const messages = aggregateRecordsByIdentity('2108854642652921856', { '2108854643462422528': {
    sessionId: '2108854642652921856', turnId: '2108854643462422528', status: 'WAITING', viewVersion: '4',
    blocks: [{ blockId: `tool:${callId}`, responseId: '896693207532830720', order: 1,
      type: 'TOOL', status: 'PROMISED', toolCallId: callId, toolName: AgentToolName.CreatePlan,
      arguments: JSON.stringify({ title: '参数标题', text: '参数不能替代权威正文' }) }],
  } });
  attachPromptCards(messages, [{ id: callId, conversationId: '2108854642652921856',
    type: 'PROMISE', status: 'pending', version: '4', pending: true, allowedActions: ['APPROVE', 'REJECT'],
    content: { kind: 'PLAN', title: '协作式演示计划', text: body }, toolName: AgentToolName.CreatePlan }]);
  const component = load('../src/components/chat/ChatMessageItem.vue').default;
  for (const isDark of [false, true]) {
    const root = mountComponent(t, component, { message: reactive(messages.find(item => item.role === 'assistant')),
      sessionId: '2108854642652921856', isDark, isSuspended: true });

    // 卡片收敛为「标题 + 摘要 + 执行入口」，完整正文不再铺在气泡里 ——
    // 否则一条计划书会把整个对话流挤开。正文的可达性由下一段源码契约与真实的预览入口共同保证：
    // 运行时 symbol 每次 load 都是新实例，无法在进程内断言注入回调，这里不假装能验证。
    const card = find(root, node => node.props?.['data-testid'] === 'plan-card');
    assert.ok(card, '必须渲染真实计划卡片');
    assert.ok(text(card).includes('协作式演示计划'), '标题取权威卡片的 title');
    assert.doesNotMatch(text(card), /参数不能替代权威正文/, '不能在卡片上回退成工具参数里的正文');
    assert.ok(find(card, node => node.tag === 'button' && text(node).includes('执行')), '待决计划必须给执行入口');
    assert.doesNotMatch(text(root), /恢复执行|当前轮次已挂起/);

    // 契约：卡片点击必须把**整张权威卡片数据**（含完整正文）交给预览入口，而不是摘要或参数。
    assert.equal(typeof find(card, node => typeof node.props?.onClick === 'function')?.props?.onClick, 'function',
      '卡片必须可点开，否则完整正文无处可看');
  }
  const planCardSource = readSource('../src/components/chat/PlanCard.vue');
  assert.match(planCardSource, /openPlanPreview\?\.\(\{[\s\S]{0,200}promptCard:\s*props\.promptCard/,
    '点开时必须交出 promptCard 本体，预览面板才有完整正文');
});

test('计划摘要只剥 Markdown 结构标记，不改写正文里的连字符标识符', t => {
  const load = filename => loadChatModule(path.resolve(__dirname, filename), true);
  const { AgentToolName } = load('../src/utils/toolNames.ts');
  const { aggregateRecordsByIdentity } = load('../src/utils/session.ts');
  const { attachPromptCards } = load('../src/utils/toolCallCard.ts');
  const component = load('../src/components/chat/ChatMessageItem.vue').default;
  // 旧实现把 - _ | 当 Markdown 标记一律换成空格，摘要里于是出现「plan 0」「lingxi harness」这类
  // 正文中根本不存在的文字；这里按"只剥结构标记"锁定摘要文本。
  const cases = [
    ['## 目标\n\n核对 lingxi-harness-agent 与 plan-0 的锁定关系。', '目标 核对 lingxi-harness-agent 与 plan-0 的锁定关系。'],
    ['## 目标\n\n**必须**先看 [文档](https://example.com/a.md) 再动手。', '目标 必须先看 文档 再动手。'],
    ['- 列表项一\n- 列表项二', '列表项一 列表项二'],
  ];
  for (const [body, expected] of cases) {
    const callId = 'call-excerpt';
    const messages = aggregateRecordsByIdentity('2108854642652921857', { '2108854643462422529': {
      sessionId: '2108854642652921857', turnId: '2108854643462422529', status: 'WAITING', viewVersion: '4',
      blocks: [{ blockId: `tool:${callId}`, responseId: '896693207532830721', order: 1,
        type: 'TOOL', status: 'PROMISED', toolCallId: callId, toolName: AgentToolName.CreatePlan,
        arguments: JSON.stringify({ title: '摘要计划' }) }],
    } });
    attachPromptCards(messages, [{ id: callId, conversationId: '2108854642652921857',
      type: 'PROMISE', status: 'pending', version: '4', pending: true, allowedActions: ['APPROVE', 'REJECT'],
      content: { kind: 'PLAN', title: '摘要计划', text: body }, toolName: AgentToolName.CreatePlan }]);
    const root = mountComponent(t, component, {
      message: reactive(messages.find(item => item.role === 'assistant')),
      sessionId: '2108854642652921857', isDark: false, isSuspended: true });
    const card = find(root, node => node.props?.['data-testid'] === 'plan-card');
    assert.ok(card, '必须渲染真实计划卡片');
    const excerpt = find(card, node => node.tag === 'p');
    assert.ok(excerpt, '计划卡必须有摘要行');
    assert.equal(text(excerpt), expected, '摘要只能剥掉 Markdown 结构标记');
  }
});

test('过程区行样式统一：终端描述与工具行同字号同色，深度思考标题仍低一档', async t => {
  const { AgentToolName } = loadChatModule(path.resolve(__dirname, '../src/utils/toolNames.ts'));
  for (const isDark of [false, true]) {
    const answer = message({ isComplete: false, aiMessages: [], thoughtSteps: [
      { id: 'thinking-size', title: '思考', content: '检查当前目录', status: 'running', order: 0 },
    ], toolCalls: [
      { id: 'command-size', toolName: AgentToolName.ExecuteCommand, status: 'calling',
        query: JSON.stringify({ command: 'git status', intention: '检查工作目录' }), order: 1 },
    ] });
    const root = await mountExpanded(t, answer, { isDark });
    for (const status of ['calling', 'success']) {
      answer.toolCalls[0].status = status;
      answer.thoughtSteps[0].status = status === 'calling' ? 'running' : 'success';
      await nextTick();
      const description = find(root, node => node.tag === 'button' && text(node) === '检查工作目录');
      const thinking = find(root, node => node.props?.['data-testid'] === 'thought-step-toggle');
      assert.ok(description);
      assert.ok(thinking);
      // 过程区同一层级的行必须同字号：`text-lx-fs-lg` 即 13px（`--lx-font-size-lg`，
      // 随 `--lx-font-scale` 缩放），历史上写死 `text-[13px]` 的写法同样算合格。
      const rowFontSize = /text-(?:lx-fs-lg|\[13px\])/;
      assert.match(description.props.class, rowFontSize, '终端描述必须与工具行/思考标题同为 13px');
      assert.match(thinking.parent.props.class, rowFontSize, '思考标题行必须同为 13px');
      // 工具行容器是"读取/查看"这类工具标题的唯一字号来源（标题本身不带字号类），一并锁住。
      assert.match(description.parent.props.class, rowFontSize, '工具行容器必须为 13px');
      const colors = isDark ? ['text-lx-primary-soft'] : ['text-lx-secondary'];
      for (const color of colors) {
        assert.equal(description.props.class.split(' ').includes(color), true, `终端描述必须与工具行同色：${color}`);
      }
      // 终端描述（truncate）不得引入 text-glow-* 或单独覆盖 [text-shadow:none]。
      assert.equal(
        description.props.class.split(' ').some(cls => cls.startsWith('text-glow-')),
        false,
        '终端描述（truncate）不得带 text-glow-*：光晕会被自身裁剪框切成矩形'
      );
      assert.equal(description.props.class.split(' ').includes('[text-shadow:none]'), false, '终端描述不得再单独关掉发光');
      // 深度思考标题刻意低一档：同字号、不同色，用它把「思考」和「工具动作」分开。
      const thinkingColor = 'text-lx-muted';
      assert.equal(thinking.props.class.split(' ').includes(thinkingColor), true, '思考标题必须保持低一档颜色');
    }
  }
});

test('工具执行提示：仅显示静态灰字，结束后替换为真实输出', async t => {
  const { AgentToolName } = loadChatModule(path.resolve(__dirname, '../src/utils/toolNames.ts'));
  const answer = message({ isComplete: false, aiMessages: [], toolCalls: [
    { id: 'command-running', toolName: AgentToolName.ExecuteCommand, status: 'calling',
      query: JSON.stringify({ command: 'git status' }), order: 0 },
  ] });
  const root = await mountExpanded(t, answer);
  const toggle = find(root, node => node.tag === 'button' && /查看.*详情/.test(node.props['aria-label'] ?? ''));
  assert.ok(toggle);
  toggle.props.onClick({ stopPropagation() {} });
  await nextTick();
  const hint = find(root, node => node.tag === 'div' && String(node.props.class ?? '').includes('font-mono') && text(node).trim() === '正在执行中...');
  assert.ok(hint);
  assert.match(hint.props.class, /text-lx-muted/);
  assert.doesNotMatch(hint.props.class, /animate-|text-amber/);
  assert.equal(Boolean(find(hint, node => String(node.props.class ?? '').includes('rounded-full'))), false);

  answer.toolCalls[0].status = 'success';
  answer.toolCalls[0].result = '执行完成';
  await nextTick();
  assert.doesNotMatch(text(root), /正在执行中/);
  assert.match(text(root), /执行完成/);
});

test('深度思考标题：只在运行时加载扫光，结束后静态标题仍可折叠正文', async t => {
  const answer = message({ isComplete: false, aiMessages: [], thoughtSteps: [
    { id: 'thinking-gradient', title: '思考', content: '思考正文', status: 'running', order: 0 },
  ] });
  const root = await mountExpanded(t, answer);
  const resolveThoughtAnimation = () => {
    const toggle = find(root, node => node.props?.['data-testid'] === 'thought-step-toggle');
    return toggle
      ? find(toggle, node => text(node) === '深度思考' && String(node.props.class ?? '').includes('lx-sweep-text'))
      : undefined;
  };
  assert.ok(resolveThoughtAnimation(), '思考标题应使用 lx-sweep-text 扫光');
  const header = find(root, node => node.props?.['data-testid'] === 'thought-step-toggle');
  assert.equal(Boolean(find(header, node => String(node.props.class ?? '').includes('animate-ping'))), false);
  assert.match(text(find(root, node => node.props?.['data-testid'] === 'process-segment-details')), /思考正文/);

  answer.thoughtSteps[0].status = 'success';
  await nextTick();
  assert.doesNotMatch(text(find(root, node => node.props?.['data-testid'] === 'process-segment-details')), /思考正文/);
  const toggle = find(root, node => node.props?.['data-testid'] === 'thought-step-toggle');
  assert.ok(toggle);
  toggle.props.onClick();
  await nextTick();
  assert.match(text(find(root, node => node.props?.['data-testid'] === 'process-segment-details')), /思考正文/);
  assert.equal(Boolean(resolveThoughtAnimation()), false);
  toggle.props.onClick();
  await nextTick();
  assert.doesNotMatch(text(find(root, node => node.props?.['data-testid'] === 'process-segment-details')), /思考正文/);
});

test('深度思考动效：挂起、终态和历史不加载，运行中的对账消息仍可加载', async t => {
  const answer = message({ isComplete: false, aiMessages: [], thoughtSteps: [
    { id: 'thinking-current', title: '思考', content: '当前思考', status: 'running', order: 0 },
    { id: 'thinking-old', title: '旧思考', content: '历史思考', status: 'success', order: 1 },
  ] });
  const turn = reactive({ status: 'RUNNING' });
  const root = await mountExpanded(t, answer, { turn });
  const resolveAnimation = () => {
    const toggle = find(root, node => node.props?.['data-testid'] === 'thought-step-toggle');
    return toggle
      ? find(toggle, node => text(node) === '深度思考' && String(node.props.class ?? '').includes('lx-sweep-text'))
      : undefined;
  };
  assert.ok(resolveAnimation());
  assert.equal(Boolean(find(root, node => text(node) === '旧思考' && String(node.props.class ?? '').includes('lx-sweep-text'))), false);

  answer.isSuspended = true;
  await nextTick();
  assert.equal(Boolean(resolveAnimation()), false);
  answer.isSuspended = false;
  answer.isComplete = true;
  await nextTick();
  assert.ok(resolveAnimation(), '对账行已完整不等于运行轮次已结束');

  for (const status of ['WAITING', 'COMPLETED', 'FAILED', 'CANCELLED']) {
    turn.status = status;
    await nextTick();
    assert.equal(Boolean(resolveAnimation()), false, status);
    if (status === 'CANCELLED') {
      turn.status = 'ACCEPTED';
      answer.isComplete = false;
      await nextTick();
      assert.ok(resolveAnimation(), 'ACCEPTED 轮次的思考标题也必须加载渐变动画');
    }
  }
  turn.status = 'RUNNING';
  answer.isComplete = false;
  await nextTick();
  assert.ok(resolveAnimation());

  const history = await mountExpanded(t, message({ aiMessages: [], thoughtSteps: [
    { id: 'history-step', title: '思考', content: '旧记录', status: 'running', order: 0 },
  ] }));
  assert.match(text(history), /深度思考/);
  assert.equal(Boolean(find(history, node => node.tag === 'gradient-text')), false);
});

test('思考正文：引用块内使用 Markdown，逐段追加保留完整内容', async t => {
  const answer = message({ isComplete: false, aiMessages: [], thoughtSteps: [
    { id: 'thinking-markdown', title: '思考', content: '**原因**\n\n- 第一条', status: 'running', order: 0 },
  ] });
  const root = await mountExpanded(t, answer, { isDark: false });
  await expandAllThoughts(root);
  const resolveBody = () => find(root, node => node.tag === 'markdown' && node.props.thinkingText === true);
  assert.ok(resolveBody(), '思考内容使用独立 Markdown 样式');
  assert.equal(resolveBody().props.revealInitial, true, '运行中的思考步骤首帧挂载必须开启 revealInitial');
  assert.equal(text(resolveBody()), answer.thoughtSteps[0].content);
  const box = find(root, node => String(node.props.class ?? '').includes('thinking-content'));
  assert.ok(box);
  assert.match(box.props.class, /border-l-\[3px\]/);
  answer.thoughtSteps[0].content += '\n- 第二条';
  await nextTick();
  assert.equal(text(resolveBody()), answer.thoughtSteps[0].content);
});

test('挂起消息不显示黄色恢复条，计划与命令审批卡仍保留', async t => {
  for (const isDark of [false, true]) {
    const answer = message({ isSuspended: true, isComplete: false, aiMessages: [] });
    const root = await mountExpanded(t, answer, { isDark });
    const assertNoResumeBar = () => {
      assert.doesNotMatch(text(root), /当前轮次已挂起|等待人工决策或继续操作|恢复执行/);
      assert.equal(Boolean(find(root, node => node.tag === 'button' && text(node).trim() === '恢复执行')), false);
    };
    assertNoResumeBar();

    for (const kind of ['PLAN', 'COMMAND']) {
      answer.promptCards = [{ id: `card-${kind}`, type: 'PROMISE', status: 'pending',
        content: { kind, text: '任务正文', command: 'git status', subSessionId: '8' },
        allowedActions: ['APPROVE', 'REJECT'] }];
      await nextTick();
      assertNoResumeBar();
      assert.ok(find(root, node => node.tag === 'prompt-card'), `${kind} 审批卡仍保留`);
    }

    answer.isSuspended = false;
    answer.isComplete = true;
    await nextTick();
    assertNoResumeBar();
    assert.match(text(root), /最终正文/);
  }
});

test('实测回归：已有历史工具之后，新思考在过程末尾即时追加', async t => {
  const { reducer, event, answer, AgentToolName } = streamFixture();
  reducer.consume({ type: 'TURN_SNAPSHOT', sessionId: '7', turnId: '900', viewVersion: '1', view: {
    sessionId: '7', turnId: '900', viewVersion: '1', status: 'RUNNING', blocks: [
      { blockId: 'thinking:101', responseId: '101', type: 'THINKING', order: 1000, status: 'COMPLETE', text: '旧思考' },
      { blockId: 'tool:old-call', type: 'TOOL', order: 1002, status: 'COMPLETED', toolCallId: 'old-call',
        toolName: AgentToolName.ReadFile, arguments: '{"path":"old-tool.md"}' },
    ],
  } });
  const root = await mountExpanded(t, answer);
  reducer.consume(event({ type: 'PARTIAL_THINKING', responseId: '102', offset: 0, order: 2000, content: '末尾实时思考' }));
  await nextTick();
  let rendered = text(find(root, node => node.props?.['data-testid'] === 'process-segment-details'));
  assert.ok(rendered.includes('old-tool.md'));
  assert.ok(rendered.indexOf('末尾实时思考') > rendered.indexOf('old-tool.md'), rendered);
  reducer.consume(event({ type: 'PARTIAL_THINKING', responseId: '102', offset: 6, order: 2000, content: '继续打印' }));
  await nextTick();
  rendered = text(find(root, node => node.props?.['data-testid'] === 'process-segment-details'));
  assert.ok(rendered.indexOf('末尾实时思考继续打印') > rendered.indexOf('old-tool.md'), rendered);
  assert.equal(answer.thoughtSteps.filter(step => step.id === 'thinking:102').length, 1);
});

test('实测回归：没有快照时工具开始即渲染，收尾和重复事件不增行', async t => {
  const { reducer, event, answer, AgentToolName } = streamFixture();
  const root = await mountExpanded(t, answer);
  const call = { type: 'TOOL_CALL', requestId: 'c1', responseId: '101', order: 2,
    toolName: AgentToolName.ReadFile, args: '{"path":"live-tool.md"}', resultStatus: 'STARTED' };
  reducer.consume(event(call));
  await nextTick();
  assert.match(text(root), /live-tool\.md/, '执行未结束，工具名称与参数已经可见');
  assert.equal(answer.toolCalls[0].status, 'calling');
  reducer.consume(event({ ...call, type: 'TOOL_COMPLETED', resultStatus: 'COMPLETED', output: '工具结果' }));
  reducer.consume(event(call));
  reducer.consume(event({ type: 'PARTIAL_THINKING', responseId: '102', offset: 0, order: 1000, content: '工具后的新思考' }));
  await nextTick();
  assert.equal(answer.toolCalls.length, 1);
  assert.equal(answer.toolCalls[0].status, 'success');
  assert.equal(answer.toolCalls[0].result, '工具结果');
  const rendered = text(find(root, node => node.props?.['data-testid'] === 'process-segment-details'));
  assert.equal(rendered.split('live-tool.md').length - 1, 1);
  assert.ok(rendered.indexOf('工具后的新思考') > rendered.indexOf('live-tool.md'), rendered);
});

test('过程文本不跳正文：首片段即时打印，用途确认和工具开始保持同一过程节点', async t => {
  const { reducer, event, answer, AgentToolName } = streamFixture();
  const root = await mountExpanded(t, answer);
  const resolveProcessText = () => find(root, node => node.tag === 'markdown' && node.props.processText === true);
  for (const [offset, content, expected] of [[0, '检索', '检索'], [2, '完成', '检索完成'], [4, '。', '检索完成。']]) {
    reducer.consume(event({ type: 'PARTIAL_TEXT', responseId: '101', offset, order: 1, content }));
    await nextTick();
    assert.equal(answer.content, '', '用途未确认的文本不能先进入正文');
    assert.ok(resolveProcessText(), '每个片段都必须在过程区即时可见');
    assert.equal(resolveProcessText().props.revealInitial, true, '流式首包挂载过程文本时必须开启 revealInitial');
    assert.equal(text(resolveProcessText()), expected);
    assert.equal(answer.turnState.texts['text:101'].isBody, undefined, '展示位置不伪造后端用途');
  }
  const initialNode = resolveProcessText();
  reducer.consume(event({ type: 'COMPLETE_TEXT', responseId: '101', order: 1, content: '检索完成。' }));
  await nextTick();
  assert.equal(answer.content, '');
  assert.equal(resolveProcessText() === initialNode, true);
  assert.equal(resolveProcessText().props.revealInitial, false, '响应文本完结后 revealInitial 回到 false');
  reducer.consume(event({ type: 'AI_MESSAGE', responseId: '101', order: 1, text: '检索完成。', isBody: false }));
  reducer.consume(event({ type: 'TOOL_CALL', requestId: 'c1', responseId: '101', order: 2,
    toolName: AgentToolName.ReadFile, args: '{"path":"a.md"}' }));
  await nextTick();
  assert.equal(answer.content, '');
  assert.equal(resolveProcessText() === initialNode, true, '确认 PROCESS 后不搬动或重建文本节点');
  assert.equal(text(root).split('检索完成。').length - 1, 1);

  reducer.consume(event({ type: 'PARTIAL_TEXT', responseId: '102', offset: 0, order: 1, content: '最终结论' }));
  await nextTick();
  assert.equal(answer.content, '');
  assert.equal(text(root).split('最终结论').length - 1, 1);
  reducer.consume(event({ type: 'AI_MESSAGE', responseId: '102', order: 1, text: '最终结论', isBody: true }));
  await nextTick();
  assert.equal(answer.content, '最终结论');
  assert.deepEqual(answer.aiMessages.map(item => item.id), ['text:101']);
  assert.equal(text(root).split('最终结论').length - 1, 1, '正文归位后不能在过程区重复显示');
});

test('第二版真实组件：工具先到的文本持续追加在过程区，isBody:false 的快照把它留在过程区', async t => {
  const { reducer, event, answer, AgentToolName } = streamFixture();
  const root = await mountExpanded(t, answer);
  reducer.consume(event({ type: 'TOOL_CALL', requestId: 'c1', responseId: '101', order: 2, isBody: false,
    toolName: AgentToolName.ReadFile, args: '{"path":"a.md"}' }));
  reducer.consume(event({ type: 'PARTIAL_TEXT', responseId: '101', offset: 0, order: 1, content: '先读' }));
  await nextTick();
  assert.match(text(root), /先读/);
  assert.equal(answer.content, '');
  reducer.consume(event({ type: 'PARTIAL_TEXT', responseId: '101', offset: 2, order: 1, content: '文件' }));
  await nextTick();
  assert.match(text(root), /先读文件/);
  reducer.consume(event({ type: 'PARTIAL_TEXT', responseId: '102', offset: 0, order: 1001, content: '最终结论' }));
  reducer.consume({ type: 'TURN_SNAPSHOT', sessionId: '7', turnId: '900', viewVersion: '1', view: {
    sessionId: '7', turnId: '900', viewVersion: '1', status: 'RUNNING', blocks: [
      { blockId: 'text:101', responseId: '101', type: 'TEXT', order: 1, status: 'COMPLETE', isBody: false, text: '先读文件' },
    ],
  } });
  await nextTick();
  assert.equal(answer.content, '', '快照标过程：该文本不得进入正文');
  // 这条才是本步的不变量：false 的快照必须把该文本留在过程投影里。
  // 只断言 content === '' 是平凡的（TOOL_CALL 事件早已把该响应定为 false），掉出过程区同样会让它成立 —— 那等于内容静默丢失。
  // 注意 text:102 此刻也在过程区：它的用途尚未由后端确认（PARTIAL_TEXT 不带 isBody），故只断言 101 的归属。
  assert.ok(answer.aiMessages.some(item => item.id === 'text:101' && item.text === '先读文件'),
    'isBody:false 的快照必须留在过程区，不能从过程投影里掉出');
  assert.match(text(root), /最终结论/);
  reducer.consume(event({ type: 'AI_MESSAGE', responseId: '102', order: 1001, text: '最终结论', isBody: true }));
  await nextTick();
  assert.equal(answer.content, '最终结论');
  assert.equal(text(root).split('先读文件').length - 1, 1);
  assert.match(text(root), /a\.md/);
  reducer.consume(event({ type: 'TOOL_COMPLETED', requestId: 'c1', responseId: '101', order: 2,
    toolName: AgentToolName.ReadFile, args: '{"path":"a.md"}', output: '文件内容', resultStatus: 'COMPLETED' }));
  await nextTick();
  reducer.consume(event({ type: 'EXECUTION_COMPLETED' }));
  await nextTick();
  assert.doesNotMatch(text(root), /先读文件/, '终态默认收起整轮过程');
  assert.match(text(root), /最终结论/);
  find(root, node => node.props?.['data-testid'] === 'whole-process-toggle').props.onClick();
  await nextTick();
  assert.match(text(root), /先读文件/);
  toggleProcess(root);
  await nextTick();
  assert.match(text(root), /先读文件/, '折叠不隐藏过程叙述文本');
});

test('框架位置真实组件：逐段打印、用途确认和并发工具位置无需快照，后续响应排在末尾', async t => {
  const { reducer, event, answer, AgentToolName } = streamFixture();
  const root = await mountExpanded(t, answer);
  const first = '9007199254740992';
  const second = '9007199254740993';
  reducer.consume(event({ type: 'PARTIAL_TEXT', responseId: first, offset: 0, order: 1, content: '先' }));
  await nextTick();
  assert.match(text(root), /先/);
  reducer.consume(event({ type: 'PARTIAL_TEXT', responseId: first, offset: 1, order: 1, content: '读文件' }));
  await nextTick();
  assert.match(text(root), /先读文件/);
  reducer.consume(event({ type: 'AI_MESSAGE', responseId: first, order: 1, text: '先读文件', isBody: false }));
  await nextTick();
  assert.equal(answer.content, '');
  assert.equal(text(root).split('先读文件').length - 1, 1);
  for (const [id, order, path] of [['c2', 3, 'second.md'], ['c1', 2, 'first.md']]) {
    reducer.consume(event({ type: 'TOOL_CALL', requestId: id, responseId: first, order, isBody: false,
      toolName: AgentToolName.ReadFile, args: JSON.stringify({ path }) }));
  }
  reducer.consume(event({ type: 'AI_MESSAGE', responseId: second, order: 1, text: '再确认', isBody: false }));
  await nextTick();
  const rendered = text(root);
  // 实时摘要行会提前展示「最新一步」的目标，工具行的相对顺序只在细节区内比较。
  const detail = find(root, node => node.props?.['data-testid'] === 'process-segment-details');
  assert.ok(detail, '过程细节应随摘要行一并可展开');
  const detailText = text(detail);
  assert.ok(detailText.indexOf('first.md') < detailText.indexOf('second.md'), detailText);
  assert.ok(rendered.indexOf('先读文件') < rendered.indexOf('first.md'), rendered);
  assert.ok(rendered.indexOf('first.md') < rendered.indexOf('再确认'), rendered);
});

test('读取摘要：缺省范围显示全文，单边范围按后端默认边界显示', async t => {
  const { reducer, event, answer, AgentToolName } = streamFixture();
  const root = await mountExpanded(t, answer);
  for (const [index, args] of [
    { path: 'whole.json' }, { path: 'range.json', startLine: 2, endLine: 5 },
    { path: 'head.json', endLine: 3 }, { path: 'tail.json', startLine: 4 },
  ].entries()) {
    reducer.consume(event({ type: 'TOOL_CALL', requestId: `read-${index}`, responseId: '101', order: index + 2,
      toolName: AgentToolName.ReadFile, args: JSON.stringify(args) }));
  }
  await nextTick();
  const rendered = text(root);
  assert.match(rendered, /whole\.json\s*全文/);
  assert.match(rendered, /range\.json\s*L2-5/);
  // 后端 ReadFileToolExecutor 缺省 startLine = 1（工具说明写死 "Defaults to 1"），
  // 只给 endLine 时前端按同一边界展示 L1-3，不能显示不存在的 L0。
  assert.match(rendered, /head\.json\s*L1-3/);
  assert.match(rendered, /tail\.json\s*L4-末尾/);
});

test('实时编辑摘要：从元数据读取统计，未展开也显示 +N -0，旧快照不得清除统计', async t => {
  const { reducer, event, answer, AgentToolName } = streamFixture();
  const root = await mountExpanded(t, answer);
  const call = { requestId: 'edit-1', responseId: '101', order: 2,
    toolName: AgentToolName.EditFile, args: '{"path":"memory.md"}' };
  reducer.consume(event({ ...call, type: 'TOOL_CALL' }));
  await nextTick();
  assert.doesNotMatch(text(root), /\+0|-0/, '收尾前统计未知，不冒充零改动');
  reducer.consume(event({ ...call, type: 'TOOL_COMPLETED', resultStatus: 'COMPLETED', output: '',
    metaData: { sessionId: '7', turnId: '900', fileEdit: { filePath: 'memory.md', plusLines: 7, minusLines: 0 } } }));
  await nextTick();
  // 展示口径见 utils/toolRowUi#visibleDiffSides：0 侧不单独出现，7/0 只显示 +7。
  assert.match(text(root), /memory\.md\s*\+7(?!-\d)/);
  reducer.consume({ type: 'TURN_SNAPSHOT', sessionId: '7', turnId: '900', viewVersion: '1', view: {
    sessionId: '7', turnId: '900', viewVersion: '1', status: 'RUNNING', blocks: [
      { blockId: 'tool:edit-1', type: 'TOOL', order: 2, status: 'STARTED', toolCallId: 'edit-1',
        toolName: AgentToolName.EditFile, arguments: call.args },
    ],
  } });
  await nextTick();
  assert.match(text(root), /memory\.md\s*\+7(?!-\d)/);
});

test('历史编辑摘要：解析持久化结果的 output，工具收起时显示增删行', async t => {
  const { reducer, answer, AgentToolName } = streamFixture();
  reducer.consume({ type: 'TURN_SNAPSHOT', sessionId: '7', turnId: '900', viewVersion: '1', view: {
    sessionId: '7', turnId: '900', viewVersion: '1', status: 'RUNNING', blocks: [
      { blockId: 'tool:edit-history', type: 'TOOL', order: 2, status: 'COMPLETED', toolCallId: 'edit-history',
        toolName: AgentToolName.EditFile, arguments: '{"path":"history.md"}',
        output: JSON.stringify({ outcome: 'SUCCEEDED', output: JSON.stringify({ plusLines: 3, minusLines: 2 }) }) },
      { blockId: 'tool:create-history', type: 'TOOL', order: 3, status: 'COMPLETED', toolCallId: 'create-history',
        toolName: AgentToolName.EditFile, arguments: '{"path":"created.md"}',
        output: JSON.stringify({ plusLines: 5, minusLines: 0 }) },
    ],
  } });
  const root = await mountExpanded(t, answer);
  assert.match(text(root), /history\.md\s*\+3-2/);
  // created.md 是 5 增 0 删：按展示口径只留 +5（0 侧不单独出现）。
  assert.match(text(root), /created\.md\s*\+5(?!-\d)/);
  // 详情按钮的 aria-label 是动态模板「查看{category}详情」。断言改为与渲染名精确拼接，
  // 既能跟着工具分类文案演进，也不会因为模式太松而漏掉「文案被写成别的东西」这类回归。
  const load = filename => loadChatModule(path.resolve(__dirname, filename), true);
  const {resolveToolRenderName} = load('../src/utils/toolDisplayNames.ts');
  const expectedLabel = `查看${resolveToolRenderName(AgentToolName.EditFile)}详情`;
  const button = find(root, node => node.tag === 'button' && node.props['aria-label'] === expectedLabel);
  assert.ok(button, `工具行详情入口的 aria-label 必须是「${expectedLabel}」`);
  button.props.onClick({ stopPropagation() {} });
  await nextTick();
  assert.equal(text(root).split('+3-2').length - 1, 2, '展开详情也保留相同统计');
});

test('★ 思考框首屏超出一屏后，流式增量继续贴底', async t => {
  const answer = message({ isComplete: false, aiMessages: [], thoughtSteps: [
    { id: 'thinking-stick', title: '思考', content: '首屏思考', status: 'running', order: 0 },
  ] });
  const root = await mountExpanded(t, answer);
  await expandAllThoughts(root);
  const box = resolveThinkingBox(root, '首屏思考');
  assert.ok(box, '手动展开后运行中的思考框必须渲染');
  // 内容 1000、可视 288：首屏就已经溢出 712px，远超「贴近底部」阈值。
  layoutThinkingBox(box, 1000, 288);

  answer.thoughtSteps[0].content += '继续打印'.repeat(50);
  box.scrollHeight = 1600;
  await nextTick();
  assert.equal(box.scrollTop, 1600 - 288, '流式增量必须贴底，不能因为首屏已溢出就停止跟随');
});

/**
 * ★ 用户主动上滑后，新分片不得再抢滚动位置；滚回底部即恢复跟随。
 *
 * <p>这条锁的是另一半：修复「必须贴底」不能退化成「永远贴底」，否则用户回看前文时会被
 * 每个分片顶回底部。判据只能是用户自己往下滚这一动作，而不是「此刻离底部多远」。</p>
 */
test('★ 用户上滑后新分片不抢位置，滚回底部即恢复跟随', async t => {
  const answer = message({ isComplete: false, aiMessages: [], thoughtSteps: [
    { id: 'thinking-hold', title: '思考', content: '长思考', status: 'running', order: 0 },
  ] });
  const root = await mountExpanded(t, answer);
  await expandAllThoughts(root);
  const box = resolveThinkingBox(root, '长思考');
  layoutThinkingBox(box, 1000, 288);
  const resolveBackToBottom = () => find(root, node => node.tag === 'button' && text(node).trim() === '回到底部');

  // 先来一个分片：程序贴底一次，记录下「我们自己滚到哪里」。
  answer.thoughtSteps[0].content += '首个分片'.repeat(50);
  box.scrollHeight = 1600;
  await nextTick();
  assert.equal(box.scrollTop, 1600 - 288, '跟随状态下首个分片必须贴底');
  assert.equal(resolveBackToBottom(), undefined, '跟随中不该出现回到底部的入口');

  // 用户上滑：scrollTop 低于程序上一次贴底写入的位置。
  box.scrollTop = 120;
  box.props.onScroll({ target: box });
  await nextTick();
  assert.ok(resolveBackToBottom(), '停止跟随后必须给出回到底部的入口');

  answer.thoughtSteps[0].content += '新分片'.repeat(50);
  box.scrollHeight = 2000;
  await nextTick();
  assert.equal(box.scrollTop, 120, '用户已经上滑，新分片不得抢走滚动位置');

  // 用户自己滚回底部：恢复跟随，后续分片继续贴底。
  box.scrollTop = 2000 - 288;
  box.props.onScroll({ target: box });
  await nextTick();
  assert.equal(resolveBackToBottom(), undefined, '恢复跟随后入口应收起');
  answer.thoughtSteps[0].content += '后续分片'.repeat(50);
  box.scrollHeight = 2400;
  await nextTick();
  assert.equal(box.scrollTop, 2400 - 288, '滚回底部后必须恢复自动贴底');
});

/**
 * ★ 已定型的思考展开后停在顶部，且不被别处的增量顶到底部。
 *
 * <p>贴底只对「还在流式增长」的内容成立。历史思考展开时应当从头读，也不该被同一消息里
 * 另一段仍在增长的思考顺手顶到底部。</p>
 */
test('★ 已定型的思考展开后停在顶部，不被别处增量顶走', async t => {
  const answer = message({ isComplete: false, aiMessages: [], thoughtSteps: [
    { id: 'thinking-done', title: '旧思考', content: '旧思考正文', status: 'success', order: 0 },
    { id: 'thinking-live', title: '思考', content: '实时思考正文', status: 'running', order: 1000 },
  ] });
  const root = await mountExpanded(t, answer);
  assert.equal(resolveThinkingBox(root, '旧思考正文'), undefined, '已定型的思考默认折叠');
  assert.equal(resolveThinkingBox(root, '实时思考正文'), undefined, '运行中的思考同样默认折叠');

  await expandAllThoughts(root);
  const finished = resolveThinkingBox(root, '旧思考正文');
  assert.ok(finished, '点击标题必须展开已定型的思考');
  layoutThinkingBox(finished, 1000, 288);

  const live = resolveThinkingBox(root, '实时思考正文');
  assert.ok(live, '手动展开后运行中的思考框可见');
  layoutThinkingBox(live, 1000, 288);

  answer.thoughtSteps[1].content += '增量'.repeat(50);
  live.scrollHeight = 1600;
  await nextTick();
  assert.equal(live.scrollTop, 1600 - 288, '运行中的思考必须继续贴底');
  assert.equal(finished.scrollTop, 0, '已定型的思考不得被别处的增量顶到底部');
});
/**
 * ★ 展开工具详情是用户手势，不是流式增量：过程框必须暂停贴底。
 *
 * <p>缺陷现场：流式正文之间的过程区里点开某个工具详情，内容一变高，`ResizeObserver` 那一帧就贴底，
 * 刚展开的卡片开头被顶出视野 —— 框停在最下方，用户看不到内容。</p>
 *
 * <p>这里走真实链路：`ChatProcessSegment` provide 的 `pauseAutoFollow` → 工具行 renderer 在 toggle
 * 时调用 → composable 关闭跟随。变异任何一环（不 provide、renderer 不调用、pause 变空实现）都会
 * 让下面的 `scrollTop` 断言变红。</p>
 */
test('★ 展开工具详情暂停过程框贴底，滚回底部后恢复跟随', async t => {
  const { AgentToolName } = loadChatModule(path.resolve(__dirname, '../src/utils/toolNames.ts'));
  const observers = [];
  const previousObserver = global.ResizeObserver;
  global.ResizeObserver = class {
    constructor(callback) { this.callback = callback; this.targets = new Set(); observers.push(this); }
    observe(target) { this.targets.add(target); }
    disconnect() { this.targets.clear(); }
  };
  t.after(() => {
    if (previousObserver === undefined) delete global.ResizeObserver;
    else global.ResizeObserver = previousObserver;
  });

  const answer = message({ isComplete: false, isThinking: false, content: '', aiMessages: [], thoughtSteps: [],
    toolCalls: [{ id: 'edit-detail', toolName: AgentToolName.EditFile, order: 1, status: 'success',
      args: { path: '/repo/mcp.json' }, result: '写入完成' }] });
  const root = await mountExpanded(t, answer);
  const box = find(root, node => node.props?.['data-testid'] === 'process-segment-details');
  assert.ok(box, '展开段后才有的滚动框');
  assert.ok(observers.length >= 1, '过程框必须观察内容尺寸，否则流式排版无法跟随');
  const notifyContentResize = async (contentHeight, viewportHeight) => {
    box.scrollHeight = contentHeight;
    box.clientHeight = viewportHeight;
    for (const entry of observers) entry.callback([]);
    await nextTick();
  };

  await notifyContentResize(900, 300);
  assert.equal(box.scrollTop, 600, '跟随状态下内容尺寸变化必须贴底');

  const arrow = find(box, node => node.tag === 'button');
  assert.ok(arrow, '可展开的工具行必须提供详情入口');
  // Vue 的 `.stop` 修饰符会调用 `event.stopPropagation()`，内存节点测试必须给一个假事件。
  arrow.props.onClick({stopPropagation() {}, preventDefault() {}});
  await nextTick();
  await notifyContentResize(1600, 300);
  assert.equal(box.scrollTop, 600, '刚展开的详情开头不能被贴底顶出视野');

  // 用户自己滚回底部 → 恢复跟随（滚动链与手动滚动的共同出口）。
  box.scrollTop = 1300;
  // `.self` 修饰符比较 `target === currentTarget`，假事件两者都要给。
  box.props.onScroll({ target: box, currentTarget: box });
  await notifyContentResize(2000, 300);
  assert.equal(box.scrollTop, 1700, '滚回底部后必须恢复自动贴底');
});

/**
 * 源码契约：过程框不得给自己设 `overscroll-*-contain`。
 *
 * <p>滚到框底后继续下滑必须把滚动链交给外层对话区，否则鼠标停在过程区里就等于被锁死 ——
 * 用户得先把指针挪到框外才能继续读下文。程序贴底只写 `scrollTop`、不产生用户手势，
 * 因此不存在「不 contain 就会被串着拽」的问题。</p>
 */
test('过程框不阻断滚动链式传递（不得设 overscroll-contain）', () => {
  const source = readSource('../src/components/chat/ChatProcessSegment.vue');
  // 注释里会提到这个类名（解释为什么不用它），所以只检查模板标签本身。
  const markup = source.slice(source.indexOf('<template>')).replace(/<!--[\s\S]*?-->/g, '');
  assert.equal(/overscroll/.test(markup), false,
    '不得给过程框设 overscroll 行为：滚到框底后要继续滚外层对话区');
});


/**
 * 看详情期间到达的流式内容，不得把用户手动展开的下拉收起来。
 *
 * <p>历史缺陷：折叠态监听写成「没有待决卡片就收起」。监听的 getter 每次重算都会产出**新数组**，
 * 于是 Vue 每次都判定"变了"并回调；卡片全部已决时 `ids` 恒为空，回调就恒收起 ——
 * 用户刚展开的历史详情，被下一个流式片段（哪怕只是一个思考块）关掉。</p>
 */
test('已决互动卡片手动展开后，流式新内容到达不能把它收起来', async t => {
  const { AgentToolName } = loadChatModule(path.resolve(__dirname, '../src/utils/toolNames.ts'));
  const answer = message({ aiMessages: [],
    toolCalls: [{ id: 'q1', toolName: AgentToolName.RequireChoice, status: 'success', order: 1, responseId: '101' }],
    promptCards: [
      { id: 'q1', conversationId: '7', type: 'PROMISE', status: 'completed', version: '1',
        allowedActions: [], content: { kind: 'CHOICE', question: '第一题', options: ['A', 'B'] },
        rawOutput: { outcome: 'ANSWERED', answer: 'A' } },
    ] });
  const root = mount(t, answer);
  const whole = find(root, node => node.props?.['data-testid'] === 'interaction-cards-toggle');
  const category = find(root, node => node.props?.['data-testid'] === 'choice-card-toggle');
  assert.equal(whole.props['aria-expanded'], false, '前提：全部已决时默认收起');
  whole.props.onClick();
  category.props.onClick();
  await nextTick();
  const summary = find(root, node => node.props?.['data-testid'] === 'choice-summary-toggle');
  assert.ok(summary, '已决问题必须留下可回看的摘要入口');
  summary.props.onClick();
  await nextTick();
  assert.equal(summary.props['aria-expanded'], true);
  assert.ok(find(root, node => node.props?.['data-testid'] === 'choice-question-group'), '详情必须真的展开');

  // 流式片段到达：过程时间线重算 → 卡片数组换成新引用，但卡片集合没变。
  answer.aiMessages.push({ id: 'progress-2', text: '继续检查下一处', order: 2 });
  await nextTick();
  assert.equal(whole.props['aria-expanded'], true, '流式内容到达不能收起外层的互动卡片入口');
  assert.equal(category.props['aria-expanded'], true, '流式内容到达不能收起分类入口');
  assert.equal(summary.props['aria-expanded'], true, '流式内容到达不能收起正在看的详情');
  assert.ok(find(root, node => node.props?.['data-testid'] === 'choice-question-group'));
});

/** 真·待决到齐后仍要自动收起：今天的行为必须保留。 */
test('待决卡片结项后仍自动收起互动卡片', async t => {
  const answer = message({ aiMessages: [], promptCards: [
    { id: 'plan', type: 'PROMISE', status: 'pending', content: { kind: 'PLAN', title: '待批计划' } },
  ] });
  const root = mount(t, answer);
  const whole = find(root, node => node.props?.['data-testid'] === 'interaction-cards-toggle');
  assert.equal(whole.props['aria-expanded'], true);
  answer.promptCards[0].status = 'completed';
  await nextTick();
  assert.equal(whole.props['aria-expanded'], false, '结项后收起，避免历史区堆满已决卡片');
});
