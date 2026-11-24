import test from 'node:test';
import assert from 'node:assert/strict';
import {createRequire} from 'node:module';
import {computed, ref} from 'vue';
import type {BranchedMenuItem} from '../src/components/common/BranchedMenu.vue';

/**
 * 深色侧栏三个分区（置顶 / 各 folder / 历史对话）的折叠开关互不影响。
 *
 * <p>曾出的缺陷：点一个 folder，另外两个分区同步展开。根因是展开态真源分裂 ——
 * 工作区有 `expandedWorkspaces`，置顶与历史**没有状态**，派生索引把它们恒报为展开；
 * 一旦点 folder 触发派生数组重算，BranchedMenu 就按「恒展开」回灌自己的本地集合。</p>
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

/** 三个分区齐活的最小场景：置顶一条、项目 A 一条、历史一条。 */
const buildVisibility = (): Visibility => {
  const module = harness.loadFromSrc('composables/sidebar/useSessionVisibility.ts', {
    moduleStubs: [I18N_STUB]
  });
  const factory = module.useSessionVisibility as (sources: unknown) => Visibility;
  return factory({
    pinnedSessions: computed(() => [{id: 'p1', title: '置顶会话'}]),
    projectGroups: computed(() => [{workspace: {id: 7, name: '项目A'}, sessions: [{id: 's1', title: '项目会话'}]}]),
    unassignedSessions: computed(() => [{id: 'u1', title: '历史会话'}]),
    expandedWorkspaces: ref<Record<string, boolean>>({'7': true}),
    fullyExpandedWorkspaces: ref<Record<string, boolean>>({})
  });
};

test('三分区各自独立：折叠某个 folder 不会把置顶/历史弹开', () => {
  const visibility = buildVisibility();
  assert.deepEqual(visibility.branchedOpenIndices.value, [0, 1, 2], '初始三个分区都应展开');

  visibility.setSectionOpen('ws-7', false);

  assert.deepEqual(visibility.branchedOpenIndices.value, [0, 2], '只有被点的分区收起，置顶与历史保持展开');
});

test('置顶/历史被手动折叠后，切任意 folder 的展开态不会把它们重新展开', () => {
  const visibility = buildVisibility();

  visibility.setSectionOpen('ws-pinned', false);
  visibility.toggleSection('ws-unassigned');
  assert.equal(visibility.isSectionOpen('ws-pinned'), false, '置顶应记住折叠');
  assert.equal(visibility.isSectionOpen('ws-unassigned'), false, '历史应记住折叠');

  visibility.setSectionOpen('ws-7', false);
  visibility.setSectionOpen('ws-7', true);

  assert.equal(visibility.isSectionOpen('ws-pinned'), false, 'folder 折叠/展开不得改动置顶');
  assert.equal(visibility.isSectionOpen('ws-unassigned'), false, 'folder 折叠/展开不得改动历史');
  assert.deepEqual(visibility.branchedOpenIndices.value, [1], '只剩 folder 处于展开态');
});

test('动作层把三分区的折叠都按语义键写回（置顶不再是 no-op）', () => {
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
      {label: '置顶', value: 'ws-pinned', raw: null, children: []},
      {label: '项目A', value: 'ws-7', raw: {id: 7, name: '项目A'}, children: []}
    ]),
    toggleWorkspaceExpand: () => {},
    setSectionOpen: (key: string, open: boolean) => written.push({key, open}),
    toggleFullyExpanded: () => {}
  });

  actions.handleBranchedToggle(0, false);
  actions.handleBranchedToggle(1, false);

  assert.deepEqual(written, [{key: 'ws-pinned', open: false}, {key: 'ws-7', open: false}]);
});
