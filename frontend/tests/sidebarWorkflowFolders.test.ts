import {describe, it} from 'node:test';
import assert from 'node:assert/strict';
import {createRequire} from 'node:module';
import {computed, ref} from 'vue';
import type {BranchedMenuChild, BranchedMenuItem} from '../src/components/common/BranchedMenu.vue';
import type {ChatSession, WorkspaceVO} from '../src/types/chat';
import {
  isWorkspaceSubFolderKey,
  partitionWorkspaceSessions,
  sessionListFolderKey,
  workflowFolderKey,
  type ProjectGroup,
} from '../src/composables/sidebar/useSessionGrouping';

const requireCjs = createRequire(import.meta.url);

interface Harness {
  loadFromSrc: (relative: string, options?: {moduleStubs?: ModuleStub[]}) => Record<string, unknown>;
}

interface ModuleStub {
  test: RegExp;
  exports: Record<string, unknown>;
}

const harness = requireCjs('./support/chatProcessHarness.cjs') as Harness;

const makeSession = (
  id: string,
  title: string,
  source: ChatSession['source'] = 'USER',
): ChatSession =>
  ({
    id,
    title,
    createdAt: 1,
    lastActivityAt: 1,
    modelId: '',
    activeTools: [],
    messages: [],
    source,
  }) as ChatSession;

describe('sidebar workspace workflow/session folders', () => {
  it('keeps flat list when no workflow sessions exist and splits into two buckets otherwise', () => {
    const plain = [makeSession('1', '普通A'), makeSession('2', '普通B')];
    assert.equal(partitionWorkspaceSessions(plain).hasWorkflowFolder, false);

    const mixed = [
      makeSession('1', '工作流A', 'WORKFLOW'),
      makeSession('2', '普通B', 'USER'),
      makeSession('3', '工作流C', 'WORKFLOW'),
    ];
    const buckets = partitionWorkspaceSessions(mixed);
    assert.equal(buckets.hasWorkflowFolder, true);
    assert.deepEqual(buckets.workflowSessions.map(s => s.id), ['1', '3']);
    assert.deepEqual(buckets.regularSessions.map(s => s.id), ['2']);
  });

  it('builds workflow and session sub-folders in BranchedMenu only for workspaces with workflow runs', () => {
    const module = harness.loadFromSrc('composables/sidebar/useSessionVisibility.ts', {
      moduleStubs: [
        {
          test: /i18n/,
          exports: {
            t: (key: string) => {
              if (key === 'chat.sidebar.workflowFolder') return '工作流';
              if (key === 'chat.sidebar.sessionListFolder') return '会话列表';
              return key;
            },
          },
        },
        {
          test: /@hugeicons\/core-free-icons/,
          exports: {Comment01Icon: ['svg']},
        },
      ],
    });

    const useSessionVisibility = module.useSessionVisibility as (sources: {
      projectGroups: ReturnType<typeof computed<ProjectGroup[]>>;
      unassignedSessions: ReturnType<typeof computed<ChatSession[]>>;
      expandedWorkspaces: ReturnType<typeof ref<Record<string, boolean>>>;
      fullyExpandedWorkspaces: ReturnType<typeof ref<Record<string, boolean>>>;
    }) => {
      branchedMenuItems: ReturnType<typeof computed<BranchedMenuItem[]>>;
    };

    const wsWithWf: WorkspaceVO = {id: '10', name: '项目甲', workDir: '/repo/a'} as WorkspaceVO;
    const wsPlain: WorkspaceVO = {id: '20', name: '项目乙', workDir: '/repo/b'} as WorkspaceVO;

    const projectGroups = computed<ProjectGroup[]>(() => [
      {
        workspace: wsWithWf,
        sessions: [
          makeSession('101', '流水线会话', 'WORKFLOW'),
          makeSession('102', '常规对话1'),
          makeSession('103', '常规对话2'),
          makeSession('104', '常规对话3'),
          makeSession('105', '常规对话4'),
          makeSession('106', '常规对话5'),
          makeSession('107', '常规对话6'),
        ],
      },
      {
        workspace: wsPlain,
        sessions: [makeSession('201', '纯普通对话')],
      },
    ]);

    const unassignedSessions = computed<ChatSession[]>(() => [
      makeSession('301', '历史工作流', 'WORKFLOW'),
    ]);

    const {branchedMenuItems} = useSessionVisibility({
      projectGroups,
      unassignedSessions,
      expandedWorkspaces: ref({}),
      fullyExpandedWorkspaces: ref({}),
    });

    // 1) 含工作流会话的工作区收敛成两个 isGroup 二级文件夹
    const wfSection = branchedMenuItems.value[0]!;
    const folders = wfSection.children as BranchedMenuChild[];
    assert.equal(folders.length, 2);
    assert.equal(folders[0]!.value, workflowFolderKey('10'));
    assert.equal(folders[0]!.label, '工作流');
    assert.equal(folders[0]!.isGroup, true);
    assert.equal(folders[0]!.badgeCount, 1);
    assert.deepEqual(folders[0]!.children?.map(c => c.value), ['101']);

    assert.equal(folders[1]!.value, sessionListFolderKey('10'));
    assert.equal(folders[1]!.label, '会话列表');
    assert.equal(folders[1]!.isGroup, true);
    assert.equal(folders[1]!.badgeCount, 6);
    assert.equal(folders[1]!.children?.[5]?.value, `more-${sessionListFolderKey('10')}`);
    assert.equal(isWorkspaceSubFolderKey(folders[0]!.value), true);
    assert.equal(isWorkspaceSubFolderKey(folders[1]!.value), true);

    // 2) 不含工作流会话的工作区保持原平铺结构
    const plainSection = branchedMenuItems.value[1]!;
    assert.deepEqual(plainSection.children?.map(c => c.value), ['201']);

    // 3) 未绑定工作区的历史分区保持平铺结构
    const historySection = branchedMenuItems.value[2]!;
    assert.deepEqual(historySection.children?.map(c => c.value), ['301']);
  });
});
