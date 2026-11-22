import test from 'node:test';
import assert from 'node:assert/strict';
import {createRequire} from 'node:module';
import {computed, ref} from 'vue';
import type {BranchedMenuChild, BranchedMenuItem} from '../src/components/common/BranchedMenu.vue';

/**
 * 深色侧栏 `BranchedMenu` 的选择回调契约。
 *
 * <p>守护的是一条被踩过一次的边界：「点会话」绝不能顺手 emit `selectWorkspace`。
 * 那个事件是**用户主动切换工作空间**的语义，如今会走 {@code switchWorkspaceTo} →
 * 建草稿会话并把 activeId 抢过去 —— 表现为「点旧会话，页面却跳到新会话、旧会话挂载不上」。
 * 亮色分支走 SidebarSessionRow，不发该事件，所以只有深色侧栏会复现。</p>
 */

const requireCjs = createRequire(import.meta.url);

interface Harness {
  loadFromSrc: (relative: string, options?: {moduleStubs?: ModuleStub[]}) => Record<string, unknown>;
}

interface ModuleStub {
  test: RegExp;
  exports: Record<string, unknown>;
}

interface Emitted {
  event: string;
  args: unknown[];
}

const harness = requireCjs('./support/chatProcessHarness.cjs') as Harness;

const sessionItem = (): BranchedMenuChild => ({
  value: '1001',
  label: '历史会话',
  raw: {id: '1001', title: '历史会话', workspaceId: 7, messages: []},
} as unknown as BranchedMenuChild);

const workspaceItem = (): BranchedMenuItem => ({
  value: 'ws-7',
  label: '项目A',
  raw: {id: 7, name: '项目A'},
} as unknown as BranchedMenuItem);

const buildActions = () => {
  const emitted: Emitted[] = [];
  const emit = (event: string, ...args: unknown[]): void => {
    emitted.push({event, args});
  };
  const module = harness.loadFromSrc('composables/sidebar/useSidebarActions.ts', {
    moduleStubs: [
      {
        test: /useConfirm/,
        exports: {
          useConfirm: () => ({
            confirm: async () => true,
            notice: () => {},
            busy: () => () => {},
          }),
        },
      },
      {test: /i18n/, exports: {t: (key: string) => key}},
    ] as ModuleStub[],
  });
  const factory = module.useSidebarActions as (options: unknown) => {
    handleBranchedSelect: (value: string, item: BranchedMenuChild | BranchedMenuItem) => void;
  };
  return {
    emitted,
    actions: factory({
      emit,
      expandedWorkspaces: ref<Record<string, boolean>>({}),
      branchedMenuItems: computed<BranchedMenuItem[]>(() => []),
      toggleWorkspaceExpand: () => {},
      toggleFullyExpanded: () => {},
    }),
  };
};

test('点击会话只发 selectSession，不发 selectWorkspace（否则会建草稿会话抢走 activeId）', () => {
  const {emitted, actions} = buildActions();
  actions.handleBranchedSelect('1001', sessionItem());

  const names = emitted.map(item => item.event);
  assert.deepEqual(names, ['selectSession']);
  assert.equal(emitted[0].args[0], '1001');
});

test('点击子会话同样只发 selectSession', () => {
  const {emitted, actions} = buildActions();
  const child = {
    value: '2002',
    label: '子代理',
    ownerSessionId: '1001',
    raw: {id: '2002', title: '子代理'},
  } as unknown as BranchedMenuChild;
  actions.handleBranchedSelect('2002', child);

  assert.deepEqual(emitted.map(item => item.event), ['selectSession']);
});

test('点击工作空间项仍是用户主动切换：只发 selectWorkspace', () => {
  const {emitted, actions} = buildActions();
  actions.handleBranchedSelect('ws-7', workspaceItem());

  assert.deepEqual(emitted.map(item => item.event), ['selectWorkspace']);
});

test('「展开显示」伪条目只切换截断态，不选中任何会话', () => {
  const {emitted, actions} = buildActions();
  actions.handleBranchedSelect('more-ws-7', {value: 'more-ws-7', label: '展开显示'} as BranchedMenuChild);

  assert.deepEqual(emitted, []);
});
