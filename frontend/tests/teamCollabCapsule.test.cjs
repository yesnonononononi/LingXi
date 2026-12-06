'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const vueRuntime = require('vue');
const { reactive, ref, nextTick, h } = vueRuntime;
const harness = require('./support/chatProcessHarness.cjs');
const { find, findAll, text, mountComponent } = harness;

const cssStub = [{ test: /\.css$/, exports: {} }];
const dockStubs = [
  ...cssStub,
  {
    test: /^vue$/,
    exports: {
      ...vueRuntime,
      Transition: { setup: (_props, { slots }) => () => slots.default?.() },
      Teleport: { setup: (_props, { slots }) => () => slots.default?.() },
      TransitionGroup: { props: ['tag'], setup: (props, { slots }) => () => h(props.tag || 'div', {}, slots.default?.()) },
    },
  },
];
const TeamCollabPanel = harness.componentFromSrc('components/chat/TeamCollabPanel.vue', {
  compileId: 'team-collab-panel',
  moduleStubs: cssStub,
});
const TaskProgressDock = harness.componentFromSrc('components/chat/TaskProgressDock.vue', {
  compileId: 'task-progress-dock',
  moduleStubs: dockStubs,
});

function createBackgroundFeed(tasks = []) {
  return {
    tasks: ref(tasks),
    error: ref(''),
    loading: ref(false),
    now: ref(Date.now()),
    runningCount: ref(tasks.filter(t => t.status === 'RUNNING').length),
    pendingCount: ref(0),
    sessionId: ref('100'),
    selectedId: ref(null),
    stoppingId: ref(null),
    stopError: ref(''),
    deletingId: ref(null),
    deletingFinished: ref(false),
    finishedCount: ref(0),
    deleteError: ref(''),
    refresh: async () => {},
    read: async () => {},
    stop: async () => {},
    removeTask: async () => {},
    removeFinished: async () => {},
    closeOutput: () => {},
    taskOutput: () => '',
  };
}

function createChecklistFeed(snapshot = null) {
  return {
    snapshot: ref(snapshot),
    error: ref(''),
    loading: ref(false),
    refresh: async () => {},
  };
}

test('TeamCollabPanel：空成员列表不渲染', t => {
  const root = mountComponent(t, TeamCollabPanel, { members: [], isDark: false });
  assert.equal(find(root, node => node.props?.['data-testid'] === 'team-collab-toggle'), undefined);
});

test('TeamCollabPanel：按运行态 / 待恢复 / 成员数展示摘要，点击展开并支持选择成员后收起', async t => {
  const members = reactive([
    { id: '11', agentName: 'CodebaseExplorer', task: '探索代码', status: 'running' },
    { id: '12', agentName: 'Tester', task: '运行单测', status: 'completed' },
  ]);
  const selected = [];
  const root = mountComponent(t, TeamCollabPanel, {
    members,
    activeSubId: '12',
    isDark: false,
    onSelectMember: id => selected.push(id),
  });

  const toggle = () => find(root, node => node.props?.['data-testid'] === 'team-collab-toggle');
  assert.ok(toggle(), '应渲染团队协作胶囊');
  assert.match(text(toggle()), /团队协作 · 1 运行中/);
  assert.equal(toggle().props['aria-expanded'], false);
  assert.equal(find(root, node => node.props?.['data-testid'] === 'team-collab-panel'), undefined);

  toggle().props.onClick();
  await nextTick();
  assert.equal(toggle().props['aria-expanded'], true);
  const panel = find(root, node => node.props?.['data-testid'] === 'team-collab-panel');
  assert.ok(panel, '点击胶囊应向上展开成员浮层');

  const rows = findAll(panel, node => node.props?.['data-slot'] === 'team-collab-row');
  assert.equal(rows.length, 2);
  assert.equal(rows[1].props['data-active'], 'true', '当前查看的成员行应有激活标记');
  assert.match(text(rows[0]), /CodebaseExplorer/);
  assert.match(text(rows[0]), /#1/);
  assert.match(text(rows[0]), /执行中/);
  assert.match(text(rows[1]), /完成/);

  // 状态切换为待恢复、全部完成时胶囊摘要联动变化
  members[0].status = 'suspended';
  await nextTick();
  assert.match(text(toggle()), /团队协作 · 1 待恢复/);

  members[0].status = 'completed';
  await nextTick();
  assert.match(text(toggle()), /团队协作 · 2 成员/);

  // 点击成员按钮：触发 selectMember 并自动收起浮层
  const firstOpen = find(rows[0], node => node.tag === 'button');
  firstOpen.props.onClick();
  await nextTick();
  assert.deepEqual(selected, ['11']);
  assert.equal(find(root, node => node.props?.['data-testid'] === 'team-collab-panel'), undefined);
});

test('TaskProgressDock：团队协作胶囊与后台任务 / 清单胶囊共存且浮层互斥', async t => {
  const prevDocument = globalThis.document;
  globalThis.document = {
    addEventListener() {},
    removeEventListener() {},
  };

  const background = createBackgroundFeed([
    { id: 'bg-1', sessionId: '100', turnId: '1', command: 'npm test', status: 'RUNNING', createAt: '2026-11-28T00:00:00Z', truncated: false },
  ]);
  const checklist = createChecklistFeed({
    checklistId: 'ck-1',
    sessionId: '100',
    title: '执行计划',
    status: 'ACTIVE',
    steps: [{ stepId: 's1', seq: 1, content: '第一步', status: 'IN_PROGRESS' }],
  });
  const subAgents = reactive([
    { id: '21', agentName: 'Explorer', task: '探索目录', status: 'running' },
  ]);
  const selectedSub = [];
  const root = mountComponent(t, TaskProgressDock, {
    background,
    checklist,
    subAgents,
    activeSubSessionId: null,
    executing: true,
    isDark: false,
    onSelectSubSession: id => selectedSub.push(id),
  });
  t.after(() => { globalThis.document = prevDocument; });

  const dock = find(root, node => node.props?.['data-testid'] === 'task-progress-dock');
  assert.ok(dock, '应渲染停靠栏');
  const bgToggle = find(root, node => node.props?.['data-testid'] === 'background-task-toggle');
  const ckToggle = find(root, node => node.props?.['data-testid'] === 'checklist-toggle');
  const teamToggle = find(root, node => node.props?.['data-testid'] === 'team-collab-toggle');
  assert.ok(bgToggle && ckToggle && teamToggle, '三个胶囊应同时显示');

  // 展开清单再切到团队协作，确保面板互斥
  ckToggle.props.onClick();
  await nextTick();
  assert.ok(find(root, node => node.props?.['data-testid'] === 'checklist-panel'));
  assert.equal(find(root, node => node.props?.['data-testid'] === 'team-collab-panel'), undefined);

  teamToggle.props.onClick();
  await nextTick();
  assert.equal(find(root, node => node.props?.['data-testid'] === 'checklist-panel'), undefined);
  const teamPanel = find(root, node => node.props?.['data-testid'] === 'team-collab-panel');
  assert.ok(teamPanel, '切换后应展开团队协作浮层');

  const memberBtn = find(teamPanel, node => node.props?.class === 'task-open');
  memberBtn.props.onClick();
  await nextTick();
  assert.deepEqual(selectedSub, ['21']);
  assert.equal(find(root, node => node.props?.['data-testid'] === 'team-collab-panel'), undefined);
});
