import test from 'node:test';
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {ref} from 'vue';
import {mergeSessionListSnapshot} from '../src/utils/sessionListMerge';
import {useSessionGrouping} from '../src/composables/sidebar/useSessionGrouping';
import {useSessionVisibility} from '../src/composables/sidebar/useSessionVisibility';
import type {ChatSession, WorkspaceVO} from '../src/types/chat';

/**
 * 首条消息受理（草稿转正）之后，侧栏要跟着变成「有名字、排在最前」的那条。
 *
 * <p>缺陷：会话名与列表位置都由后端算（首条提问改名 + update_time 重排），前端却在转正后
 * 什么都不取 —— 名字一直挂着占位「新会话」，行还停在本地数组的旧位置（组尾），
 * 被「展开显示」折叠掉，用户不切会话就永远看不到它。</p>
 *
 * <p>修法钉在 {@code useChatView} 的发送链路：转正即重拉一次权威列表（{@code reconcileSessionList}），
 * 前端不自己取名、不自己排序。</p>
 */

const session = (id: string, extra: Partial<ChatSession> = {}): ChatSession => ({
  id, title: id, createdAt: 0, lastActivityAt: 0, modelId: '', activeTools: [], messages: [], ...extra
});

const workspace = (id: number): WorkspaceVO => ({id, name: `工作区-${id}`, workDir: `D:/ws/${id}`} as WorkspaceVO);

const read = (relative: string): string => readFileSync(new URL(relative, import.meta.url), 'utf8');

test('转正后重拉列表：会话名取库、行回到组内可见区，不再被「展开显示」藏起来', () => {
  const ws = workspace(1);
  const wsId = '1';
  // 后端权威列表：转正会话按 update_time 排在该组第一，名字是首条提问的截断。
  const snapshot = [
    session('old-0', {workspaceId: wsId}),
    session('promoted', {workspaceId: wsId, title: '现在有个问题, 会话名是第一条消息'}),
    session('old-1', {workspaceId: wsId}),
    session('old-2', {workspaceId: wsId}),
    session('old-3', {workspaceId: wsId}),
    session('old-4', {workspaceId: wsId}),
    session('old-5', {workspaceId: wsId}),
  ];
  // 本地这一份是缺陷现场：转正行还叫「新会话」，而且停在数组末尾（拼在快照里没有的位置）。
  const local = [
    session('old-0', {workspaceId: wsId}),
    session('old-1', {workspaceId: wsId}),
    session('old-2', {workspaceId: wsId}),
    session('old-3', {workspaceId: wsId}),
    session('old-4', {workspaceId: wsId}),
    session('old-5', {workspaceId: wsId}),
    session('promoted', {workspaceId: wsId, title: '新会话'}),
  ];

  const visibleOf = (sessions: ChatSession[]): string[] => {
    const grouping = useSessionGrouping({
      sessions: ref(sessions),
      workspaces: ref([ws]),
      filterQuery: ref(''),
      isSortAsc: ref(false)
    });
    const visibility = useSessionVisibility({
      projectGroups: grouping.projectGroups,
      unassignedSessions: grouping.unassignedSessions,
      expandedWorkspaces: ref({}),
      fullyExpandedWorkspaces: ref({})
    });
    return visibility.limitSessions(wsId, grouping.projectGroups.value[0]!.sessions).map(item => item.id);
  };

  assert.ok(!visibleOf(local).includes('promoted'),
    '不重拉就是缺陷本身：转正行停在组尾，被「展开显示（共 N 条）」折叠掉');

  const merged = mergeSessionListSnapshot(local, snapshot);
  assert.equal(merged[1]!.id, 'promoted', '次序取后端：转正会话回到它 update_time 该在的位置');
  assert.equal(merged[1]!.title, '现在有个问题, 会话名是第一条消息', '名字取后端，不留占位「新会话」');
  assert.deepEqual(visibleOf(merged).slice(0, 2), ['old-0', 'promoted'], '重拉后它必须落在组内可见的 5 条里');
});

test('受理链路：转正必须重拉一次会话列表，发送与旁路投递共用同一份对齐', () => {
  const source = read('../src/views/chat/useChatView.ts');

  // 转正对齐只有一份实现：两条受理路径（输入区发送 / 行评论送审这类旁路投递）都调它。
  // 各写一份的话，总有一条路径留「消息已进库、列表还挂着草稿位」的状态。
  const helperIndex = source.indexOf('const applyAcceptedSession = ');
  assert.ok(helperIndex >= 0, '转正对齐必须收敛成一个函数，不许在每条受理路径各写一遍');
  const block = source.slice(helperIndex, helperIndex + 800);
  assert.match(block, /isDraft === true;/, '转正判据必须先判再置 false，置早了就永远判不到');
  assert.match(block, /isDraft = false;/, '转正后仍要本地摘掉草稿标识');
  assert.match(block, /void sessionList\.reconcileSessionList\(\);/,
    '转正必须重拉权威列表：删掉这行，名字停在「新会话」、行退回「展开显示」的老 bug 立刻复活');

  assert.ok(source.includes('applyAcceptedSession(acceptance.sessionId);'),
    '输入区发送受理成功后必须走这份对齐');
  const externalIndex = source.indexOf('const handleExternalAcceptance = ');
  assert.ok(externalIndex >= 0, '旁路投递必须有独立入口：它没有乐观气泡与输入区草稿，不能硬塞进 handleSendMessage');
  const externalBlock = source.slice(externalIndex, externalIndex + 900);
  assert.match(externalBlock, /applyAcceptedSession\(target\);/, '旁路投递受理后同样要摘草稿标识并重拉列表');
  assert.match(externalBlock, /reconcileSessionAfterStream\(target\)/,
    '目标就是当前会话时必须回查正文，否则「消息发出去了、界面上没有」还是要刷新才看得到');
});
