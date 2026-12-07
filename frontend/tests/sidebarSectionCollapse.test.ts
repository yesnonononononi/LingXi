import test from 'node:test';
import assert from 'node:assert/strict';
import {createRequire} from 'node:module';
import {createSSRApp, computed, ref} from 'vue';
import {renderToString} from '@vue/server-renderer';
import {createServer} from 'vite';
import {fileURLToPath} from 'node:url';
import type {BranchedMenuItem} from '../src/components/common/BranchedMenu.vue';
import {useWorkspaceExpansion} from '../src/composables/sidebar/useWorkspaceExpansion';
import type {ProjectGroup} from '../src/composables/sidebar/useSessionGrouping';

/**
 * 深色侧栏各分区（各 folder + 历史对话）的折叠开关互不影响。
 *
 * <p>曾出的缺陷：点一个 folder，另外的分区同步展开。根因是展开态真源分裂 ——
 * 工作区有 `expandedWorkspaces`，历史对话**没有状态**，派生索引把它恒报为展开；
 * 一旦点 folder 触发派生数组重算，BranchedMenu 就按「恒展开」回灌自己的本地集合。</p>
 *
 * <p>（置顶分区已取消，置顶会话改为所属 folder 的第一行，这里不再有 ws-pinned 这一路。）</p>
 */

const requireCjs = createRequire(import.meta.url);

interface ModuleStub {
  test: RegExp;
  exports: Record<string, unknown>;
}

interface Harness {
  loadFromSrc: (relative: string, options?: {moduleStubs?: ModuleStub[]}) => Record<string, unknown>;
}

interface Visibility {
  isSectionOpen: (key: string) => boolean;
  setSectionOpen: (key: string, open: boolean) => void;
  toggleSection: (key: string) => void;
  branchedMenuItems: {value: BranchedMenuItem[]};
  branchedOpenIndices: {value: number[]};
}

const harness = requireCjs('./support/chatProcessHarness.cjs') as Harness;

const I18N_STUB: ModuleStub = {test: /i18n/, exports: {t: (key: string) => key}};

/** 分区齐活的最小场景：项目 A 一条、历史一条。 */
const buildVisibility = (): Visibility => {
  const module = harness.loadFromSrc('composables/sidebar/useSessionVisibility.ts', {
    moduleStubs: [I18N_STUB]
  });
  const factory = module.useSessionVisibility as (sources: unknown) => Visibility;
  return factory({
    projectGroups: computed(() => [{workspace: {id: 7, name: '项目A'}, sessions: [{id: 's1', title: '项目会话'}]}]),
    unassignedSessions: computed(() => [{id: 'u1', title: '历史会话'}]),
    expandedWorkspaces: ref<Record<string, boolean>>({'7': true}),
    fullyExpandedWorkspaces: ref<Record<string, boolean>>({})
  });
};

test('各分区独立：折叠某个 folder 不会把历史分区弹开', () => {
  const visibility = buildVisibility();
  assert.deepEqual(visibility.branchedOpenIndices.value, [0, 1], '初始两个分区都应展开');

  visibility.setSectionOpen('ws-7', false);

  assert.deepEqual(visibility.branchedOpenIndices.value, [1], '只有被点的分区收起，历史保持展开');
});

test('历史被手动折叠后，切任意 folder 的展开态不会把它重新展开', () => {
  const visibility = buildVisibility();

  visibility.toggleSection('ws-unassigned');
  assert.equal(visibility.isSectionOpen('ws-unassigned'), false, '历史应记住折叠');

  visibility.setSectionOpen('ws-7', false);
  visibility.setSectionOpen('ws-7', true);

  assert.equal(visibility.isSectionOpen('ws-unassigned'), false, 'folder 折叠/展开不得改动历史');
  assert.deepEqual(visibility.branchedOpenIndices.value, [0], '只剩 folder 处于展开态');
});

test('动作层把分区的折叠都按语义键写回', () => {
  const module = harness.loadFromSrc('composables/sidebar/useSidebarActions.ts', {
    moduleStubs: [
      {test: /useConfirm/, exports: {useConfirm: () => ({confirm: async () => true})}},
      I18N_STUB
    ]
  });
  const factory = module.useSidebarActions as (options: unknown) => {
    handleBranchedToggle: (index: number, open: boolean) => void;
  };
  const written: Array<{key: string; open: boolean}> = [];
  const actions = factory({
    emit: () => {},
    branchedMenuItems: computed<BranchedMenuItem[]>(() => [
      {label: '项目A', value: 'ws-7', raw: {id: 7, name: '项目A'}, children: []},
      {label: '历史对话', value: 'ws-unassigned', raw: null, children: []}
    ]),
    toggleWorkspaceExpand: () => {},
    setSectionOpen: (key: string, open: boolean) => written.push({key, open}),
    toggleFullyExpanded: () => {}
  });

  actions.handleBranchedToggle(0, false);
  actions.handleBranchedToggle(1, false);

  assert.deepEqual(written, [{key: 'ws-7', open: false}, {key: 'ws-unassigned', open: false}]);
});

test('空工作区不允许触发展开，也不进入 branchedOpenIndices', () => {
  const module = harness.loadFromSrc('composables/sidebar/useSessionVisibility.ts', {
    moduleStubs: [I18N_STUB]
  });
  const factory = module.useSessionVisibility as (sources: unknown) => Visibility;
  const expandedWorkspaces = ref<Record<string, boolean>>({'7': false, '8': false});
  const visibility = factory({
    projectGroups: computed(() => [
      {workspace: {id: 7, name: '空项目'}, sessions: []},
      {workspace: {id: 8, name: '有会话项目'}, sessions: [{id: 's1', title: '会话一'}]}
    ]),
    unassignedSessions: computed(() => []),
    expandedWorkspaces,
    fullyExpandedWorkspaces: ref<Record<string, boolean>>({})
  });

  assert.equal(visibility.isSectionOpen('ws-7'), false);
  visibility.setSectionOpen('ws-7', true);
  visibility.toggleSection('ws-7');
  assert.equal(expandedWorkspaces.value['7'], false, '空工作区不得被写入展开态');
  assert.equal(visibility.isSectionOpen('ws-7'), false);
  assert.deepEqual(visibility.branchedOpenIndices.value, []);

  // 有会话的工作区仍正常切换
  visibility.setSectionOpen('ws-8', true);
  assert.equal(expandedWorkspaces.value['8'], true);
  assert.equal(visibility.isSectionOpen('ws-8'), true);
  assert.deepEqual(visibility.branchedOpenIndices.value, [1]);

  // 即使历史展开态曾为 true，一旦变成空工作区，也不应再报为展开
  expandedWorkspaces.value['7'] = true;
  assert.equal(visibility.isSectionOpen('ws-7'), false);
  assert.deepEqual(visibility.branchedOpenIndices.value, [1]);
  visibility.setSectionOpen('ws-7', false);
  assert.equal(expandedWorkspaces.value['7'], false, '应允许显式收起清理历史展开态');
});

test('useWorkspaceExpansion 在工作区无可见会话时不通过 toggleWorkspaceExpand 展开', () => {
  const workspaces = ref([{id: '1', name: '空项目', workDir: '/w/1'}, {id: '2', name: '有项目', workDir: '/w/2'}]);
  const groups = ref<ProjectGroup[]>([
    {workspace: {id: '1', name: '空项目', workDir: '/w/1'}, sessions: []},
    {workspace: {id: '2', name: '有项目', workDir: '/w/2'}, sessions: [{id: 's1', title: '会话'} as never]}
  ]);
  const {expandedWorkspaces, toggleWorkspaceExpand} = useWorkspaceExpansion({
    workspaces: computed(() => workspaces.value),
    activeSessionId: computed(() => null),
    sessions: computed(() => groups.value.flatMap(g => g.sessions)),
    projectGroups: computed(() => groups.value)
  });

  toggleWorkspaceExpand('1');
  assert.equal(expandedWorkspaces.value['1'], false, '无会话工作区点击切换不得置为 true');

  toggleWorkspaceExpand('2');
  assert.equal(expandedWorkspaces.value['2'], true, '有会话工作区点击切换应正常展开');
});

const rootDir = fileURLToPath(new URL('..', import.meta.url));

test('SSR 渲染验证：暗色与亮色侧栏在工作区无会话时不呈现可展开态', async () => {
  const server = await createServer({
    root: rootDir,
    server: {middlewareMode: true, hmr: false},
    appType: 'custom'
  });
  try {
    const Sidebar = (await server.ssrLoadModule('/src/components/chat/Sidebar.vue')).default;
    const i18n = await server.ssrLoadModule('/src/i18n/index.ts');
    i18n.useI18n().locale.value = 'zh-CN';
    const theme = await server.ssrLoadModule('/src/composables/useTheme.ts');

    const props = {
      sessions: [{
        id: 's1',
        title: '有会话条目',
        workspaceId: '2',
        workDir: '/w/2',
        runStatus: 'IDLE',
        lastOutcome: null,
        createTime: null
      }],
      activeSessionId: null,
      workspaces: [
        {id: '1', name: '空工作区', workDir: '/w/1'},
        {id: '2', name: '非空工作区', workDir: '/w/2'}
      ],
      activeWorkspaceId: null,
      isCollapsed: false
    };

    // 1) 暗色分支（BranchedMenu）
    theme.useTheme().setTheme('dark');
    const darkHtml = await renderToString(createSSRApp(Sidebar, props));
    const emptyIdxDark = darkHtml.indexOf('空工作区');
    const nonEmptyIdxDark = darkHtml.indexOf('非空工作区');
    assert.ok(emptyIdxDark >= 0 && nonEmptyIdxDark > emptyIdxDark);
    const emptySectionStartDark = darkHtml.lastIndexOf('data-slot="tree-section"', emptyIdxDark);
    const nonEmptySectionStartDark = darkHtml.lastIndexOf('data-slot="tree-section"', nonEmptyIdxDark);
    assert.ok(emptySectionStartDark >= 0 && nonEmptySectionStartDark > emptySectionStartDark);
    const emptySectionDark = darkHtml.slice(emptySectionStartDark, nonEmptySectionStartDark);
    assert.ok(emptySectionDark.includes('cursor-default'), '暗色空工作区应使用 cursor-default');
    assert.ok(!emptySectionDark.includes('aria-expanded'), '暗色空工作区不应输出 aria-expanded');
    assert.ok(!emptySectionDark.includes('data-open'), '暗色空工作区不应输出 data-open');
    assert.ok(!emptySectionDark.includes('[grid-template-rows:0fr]'), '暗色空工作区不应渲染空白折叠容器');
    const nonEmptySectionDark = darkHtml.slice(nonEmptySectionStartDark);
    assert.ok(nonEmptySectionDark.includes('aria-expanded'), '暗色有会话工作区应保留 aria-expanded');
    assert.ok(nonEmptySectionDark.includes('cursor-pointer'), '暗色有会话工作区应保留 cursor-pointer');

    // 2) 亮色分支（SidebarWorkspaceTree）
    theme.useTheme().setTheme('light');
    const lightHtml = await renderToString(createSSRApp(Sidebar, props));
    const emptyIdxLight = lightHtml.indexOf('空工作区');
    const nonEmptyIdxLight = lightHtml.indexOf('非空工作区');
    assert.ok(emptyIdxLight >= 0 && nonEmptyIdxLight > emptyIdxLight);
    const emptyGroupStartLight = lightHtml.lastIndexOf('data-slot="workspace-group"', emptyIdxLight);
    const nonEmptyGroupStartLight = lightHtml.lastIndexOf('data-slot="workspace-group"', nonEmptyIdxLight);
    assert.ok(emptyGroupStartLight >= 0 && nonEmptyGroupStartLight > emptyGroupStartLight);
    const emptyGroupLight = lightHtml.slice(emptyGroupStartLight, nonEmptyGroupStartLight);
    assert.ok(emptyGroupLight.includes('cursor-default'), '亮色空工作区应使用 cursor-default');
    assert.ok(emptyGroupLight.includes('invisible'), '亮色空工作区箭头应隐藏（invisible）');
    assert.ok(!emptyGroupLight.includes('rotate-90'), '亮色空工作区不应渲染旋转展开态');
    const nonEmptyGroupLight = lightHtml.slice(nonEmptyGroupStartLight);
    assert.ok(nonEmptyGroupLight.includes('cursor-pointer'), '亮色有会话工作区应保留 cursor-pointer');
    assert.ok(!nonEmptyGroupLight.includes('invisible'), '亮色有会话工作区箭头应可见');
  } finally {
    await server.close();
  }
});
