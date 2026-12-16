import test from 'node:test';
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {ref} from 'vue';
import {mergeSessionListSnapshot} from '../src/utils/sessionListMerge';
import {useSessionGrouping} from '../src/composables/sidebar/useSessionGrouping';
import {SESSION_VISIBLE_LIMIT, useSessionVisibility} from '../src/composables/sidebar/useSessionVisibility';
import {applySessionState} from '../src/views/chat/useApplicationSessionState';
import {PIN_PATH} from '../src/utils/sessionPinIcons';
import {messages} from '../src/i18n/messages';
import type {ChatMessage, ChatSession, SessionVO, WorkspaceVO} from '../src/types/chat';

const session = (id: string, extra: Partial<ChatSession> = {}): ChatSession => ({
  id, title: id, createdAt: 0, lastActivityAt: 0, modelId: '', activeTools: [], messages: [], ...extra
});

const workspace = (id: number): WorkspaceVO => ({id, name: `工作区-${id}`, workDir: `D:/ws/${id}`} as WorkspaceVO);

const state = (version: string, isPinned: boolean): SessionVO => ({
  id: 'a', version, isRead: true, isPinned, renderStatus: null, runStatus: 'IDLE', lastOutcome: null
});

const read = (relative: string): string => readFileSync(new URL(relative, import.meta.url), 'utf8');

test('SP-1 列表快照重排：顺序取后端，已加载正文不许被清空', () => {
  const message = {content: '已到达的正文'} as ChatMessage;
  const local = [
    session('a', {messages: [message], isPinned: false}),
    session('b', {isPinned: true}),
    session('temp-1')
  ];
  const snapshot = [session('b', {isPinned: true}), session('a', {isPinned: false})];

  const merged = mergeSessionListSnapshot(local, snapshot);

  assert.deepEqual(merged.map(item => item.id), ['b', 'a', 'temp-1'], '次序取后端，快照里没有的本地会话接在后面');
  assert.equal(merged[1]!.messages.length, 1, '列表接口不带正文，合并不得把已加载消息覆盖成空');
});

test('SP-2 置顶会话留在自己的 folder 里，只是排到组首', () => {
  const sessions = ref([
    session('b', {workspaceId: '1'}),
    session('a', {isPinned: true, workspaceId: '1'}),
    session('c')
  ]);

  const {projectGroups, unassignedSessions} = useSessionGrouping({
    sessions,
    workspaces: ref([workspace(1)]),
    filterQuery: ref(''),
    isSortAsc: ref(false)
  });

  assert.deepEqual(projectGroups.value[0]!.sessions.map(item => item.id), ['a', 'b'],
    '置顶会话排到所属 folder 最前，未置顶的保持后端顺序');
  assert.deepEqual(unassignedSessions.value.map(item => item.id), ['c'], '置顶会话不再被搬到跨工作区的置顶分区');
});

test('SP-8 草稿会话不进任何分区，但打开它时项目仍要高亮', () => {
  const sessions = ref([
    session('draft', {isDraft: true, workspaceId: '1'}),
    session('b', {workspaceId: '1'})
  ]);

  const {projectGroups, unassignedSessions, isWorkspaceActive} = useSessionGrouping({
    sessions,
    workspaces: ref([workspace(1)]),
    filterQuery: ref(''),
    isSortAsc: ref(false)
  });

  assert.deepEqual(projectGroups.value[0]!.sessions.map(item => item.id), ['b'],
    '草稿会话常驻树里就是用户抱怨的「新会话」幽灵行');
  assert.deepEqual(unassignedSessions.value.map(item => item.id), [], '草稿也不该落到历史分组');
  assert.equal(isWorkspaceActive(workspace(1), null, 'draft'), true,
    '藏起来不等于不存在：当前正停在草稿会话上时，侧栏项目仍要按它高亮');
  assert.equal(isWorkspaceActive(workspace(1), null, 'b'), true, 'isDraft 缺省即普通会话，照常显示');
});

test('SP-3 置顶会话一定落在组的可见前 5 条里，不会被「展开显示」藏起来', () => {
  const normal = Array.from({length: SESSION_VISIBLE_LIMIT + 2}, (_, index) => session(`n${index}`, {workspaceId: '1'}));
  const pinned = session('pinned-late', {isPinned: true, workspaceId: '1'});
  // 置顶会话在数组末尾（后端按最近活跃排序时它可能排在最后）
  const sessions = ref([...normal, pinned]);
  const grouping = useSessionGrouping({
    sessions,
    workspaces: ref([workspace(1)]),
    filterQuery: ref(''),
    isSortAsc: ref(false)
  });

  const visibility = useSessionVisibility({
    projectGroups: grouping.projectGroups,
    unassignedSessions: grouping.unassignedSessions,
    expandedWorkspaces: ref({}),
    fullyExpandedWorkspaces: ref({})
  });

  const visible = visibility.limitSessions('1', grouping.projectGroups.value[0]!.sessions).map(item => item.id);
  assert.equal(visible[0], 'pinned-late', '置顶会话必须排在组首');
  assert.equal(visibility.branchedMenuItems.value[0]!.value, 'ws-1', '暗色树的首个分区是 folder，不再是置顶分区');
});

test('SP-4 状态帧写回置顶：漏了就等于每来一帧就把 pin 抹掉', () => {
  const target = session('a');

  applySessionState(target, state('1', true));
  assert.equal(target.isPinned, true);

  applySessionState(target, state('2', false));
  assert.equal(target.isPinned, false);
});

test('SP-5 三处 isPinned 映射必须齐（漏一处就是刷新或实时帧之后 pin 消失）', () => {
  const chatService = read('../src/services/chat.ts');
  assert.ok(chatService.includes('isPinned: item.isPinned'), 'fetchSessions 映射缺 isPinned');
  assert.ok(chatService.includes('isPinned: meta?.isPinned'), 'fetchSessionDetail 映射缺 isPinned');

  const applicationState = read('../src/views/chat/useApplicationSessionState.ts');
  assert.ok(applicationState.includes('session.isPinned = state.isPinned'), 'applySessionState 未写回置顶');
  assert.ok(applicationState.includes('isPinned: state.isPinned,'), '状态新建的会话壳未带置顶');

  // 事件链：侧栏 emit → 宿主监听，断任何一节都是「点了没反应」。
  assert.ok(read('../src/components/chat/Sidebar.vue').includes('(e: \'togglePin\', id: string): void;'));
  assert.ok(read('../src/views/chat/ChatView.vue').includes('@togglePin="handleTogglePin"'));
});

test('SP-6 置顶与取消置顶是两个不同的动作文案（同一句文案会让用户不知道点了会变成什么）', () => {
  assert.ok(PIN_PATH.startsWith('M'), '置顶标识缺图标路径');

  const menu = read('../src/components/chat/SessionRowMenu.vue');
  assert.ok(menu.includes('session.isPinned === true ? t(\'chat.sidebar.unpin\') : t(\'chat.sidebar.pin\')'),
    '菜单首项必须按 isPinned 切换「置顶会话 / 取消置顶」');
});

test('SP-7 两套主题都接上了 pin 入口，会话行只剩一份行模板', () => {
  const tree = read('../src/components/chat/SidebarWorkspaceTree.vue');
  assert.ok(!tree.includes('data-testid="sidebar-pinned-group"'), '置顶分区已取消，不许回流');
  assert.ok(!tree.includes('ws-pinned'), '暗色树里不许再有专属的置顶分区图标分支');
  assert.ok(tree.includes('item.raw.isPinned === true'), '暗色行没有按 isPinned 渲染置顶标识');

  const rowUsages = tree.split('<SidebarSessionRow').length - 1;
  assert.ok(rowUsages >= 2, `会话行都该走 SidebarSessionRow（两处既有列表），实际只有 ${rowUsages} 处`);

  // pin 之后会话要滑到组首：两套渲染路径都得有 TransitionGroup 的 move 动画
  assert.ok(tree.includes('name="session-move"'), '亮色列表缺位移动画容器');
  assert.ok(read('../src/components/common/BranchedMenu.vue').includes('name="bm-row-move"'),
    '暗色树缺位移动画容器');

  const sidebar = read('../src/components/chat/Sidebar.vue');
  assert.ok(!sidebar.includes('PINNED_GROUP_KEY'), '侧栏不再插置顶分区');
  assert.ok(!sidebar.includes("kind: 'pinned',"), '插槽契约不再产出 pinned 分组');
});

test('SP-10 置顶标识常驻：不 hover 也能看出置顶，且不在 hover 操作条里', () => {
  const row = read('../src/components/chat/SidebarSessionRow.vue');
  const badgeAt = row.indexOf('data-testid="session-pin-badge"');
  const actionsAt = row.indexOf('data-slot="session-row-actions"');

  assert.ok(badgeAt > 0, '会话行缺常驻置顶标识');
  assert.ok(actionsAt > badgeAt, '置顶标识被放进了 hover 才出现的操作条里 —— 静止态还是看不出置顶');
  assert.ok(row.includes('v-if="session.isPinned === true"'), '置顶标识必须按 isPinned 显隐');
  assert.ok(row.includes("text-lx-warning"), '置顶标识要用警示色（橙黄），否则与普通图标没区别');
  // 位置在状态点之前：状态点得继续贴行尾，各行状态点的纵向对齐不能被置顶与否左右
  assert.ok(badgeAt < row.indexOf('<SessionStateIndicator'), '置顶标识要排在状态点之前');
  // 「距今天数」夹在置顶标识与状态点之间，且不进 hover 操作条
  const ageBadgeAt = row.indexOf('<SessionAgeBadge');
  assert.ok(ageBadgeAt > badgeAt, '距今天数要排在置顶标识之后');
  assert.ok(ageBadgeAt < row.indexOf('<SessionStateIndicator'), '距今天数要排在贴行尾的状态点之前');
  assert.ok(ageBadgeAt < actionsAt, '距今天数不该塞进 hover 操作条里');

  const zh = messages['zh-CN'] as Record<string, Record<string, Record<string, string>>>;
  const en = messages['en-US'] as Record<string, Record<string, Record<string, string>>>;
  assert.ok(zh.chat.sidebar.pinnedBadge, '缺中文「已置顶」文案');
  assert.ok(en.chat.sidebar.pinnedBadge, '缺英文置顶文案');
});

test('SP-9 行内操作压在标题上时必须让标题让位，不能靠半透明垫底遮挡', () => {
  const row = read('../src/components/chat/SidebarSessionRow.vue');
  assert.ok(row.includes('data-slot="session-row-actions"'), '行内操作缺语义锚点');

  // `--lx-surface-hover` / `--lx-accent-soft` 都是 rgba 半透明，垫底压根遮不住标题；
  // 液态玻璃主题还会把会话行底色换成 accent 混 control-surface，与垫底色不同，
  // 标题尾巴就从 ⋯ 按钮底下透出来。所以 hover 时标题必须自己留出操作条宽度：
  // 1 个按钮 16px + 胶囊 px 8 = 24，加 right-1 的 4px 取 28。
  assert.ok(row.includes('group-hover/session:pr-[1.75rem]'), 'hover 时标题没给行内操作让位');
  assert.ok(!row.includes("activeId === session.id ? 'bg-lx-accent-soft' : 'bg-lx-surface-hover'"),
    '行内操作又改回随主题变色的半透明垫底（遮不住文字，只会出现一块错色方块）');

  // 暗色分支走 BranchedMenu 的 item-actions：它在 flex 流内定宽，天然不压标题。
  // 若被改成绝对定位，这条会红 —— 两边必须保持「要么让位、要么参与布局」。
  const tree = read('../src/components/chat/SidebarWorkspaceTree.vue');
  assert.ok(tree.includes('#item-actions'), '暗色行内操作没挂在 item-actions 插槽上');
  assert.ok(read('../src/components/common/BranchedMenu.vue').includes('shrink-0 flex items-center ml-auto'),
    'item-actions 容器必须留在 flex 流内，不能被改成绝对定位');
});
