/**
 * 挂载首页的初始化写入顺序：会话列表与工作区列表是侧栏分区的两个输入，必须原子落库。
 *
 * <p>回归的缺陷：`loadInitialData` 曾串行 `await`，会话先落库、工作区后落库，中间那段窗口里
 * `useSessionGrouping` 拿到的 `workspaces` 还是空数组 ⇒ 所有带 `workspaceId` 的会话被判定为游离，
 * 整批闪进「历史对话」，工作区接口回来后又搬家（用户报的「会话项意外短暂出现在历史对话」）。</p>
 *
 * <p>断言方式刻意不用「同一帧里两处都写了」这种结果断言，而是**在工作区响应挂起期间**检查会话列表：
 * 串行实现到这一刻必然已经写完会话，直接红。</p>
 */
import test from 'node:test';
import assert from 'node:assert/strict';
import {ref} from 'vue';
import {createPinia, setActivePinia} from 'pinia';
import type {ChatSession, WorkspaceVO} from '../src/types/chat';
import {chatApi} from '../src/services/chat';
import {useUserConfigStore} from '../src/stores/userConfigStore';
import {useChatWorkspace} from '../src/views/chat/useChatWorkspace';

const SESSION: ChatSession = {
  id: '101',
  title: '归属工作区的会话',
  workspaceId: '7',
  createdAt: 1,
  lastActivityAt: 1,
  modelId: '',
  activeTools: [],
  messages: [],
  source: 'USER',
};

const WORKSPACE: WorkspaceVO = {id: 7, name: 'LingXi', workDir: 'D:/Code/LingXi'};

/** 视口桩：Node 没有 window，侧栏自动收起由注入的宽视口兑住（不触发窄窗收起）。 */
const WIDE_VIEWPORT = {width: () => 1440, visible: () => true, onResize: () => () => {}};

/** 手动控制的 Promise：让「工作区响应」停在半路，以便观察中间态。 */
function deferred<T>(): {promise: Promise<T>; resolve: (value: T) => void} {
  let resolve!: (value: T) => void;
  const promise = new Promise<T>(res => { resolve = res; });
  return {promise, resolve};
}

/** 冲干当前微任务队列（串行实现的会话写入就在这之后生效）。 */
async function flushMicrotasks(rounds = 5): Promise<void> {
  for (let i = 0; i < rounds; i++) await Promise.resolve();
}

test('工作区列表未到齐时，会话列表不许先落库', async () => {
  setActivePinia(createPinia());
  useUserConfigStore().load = async () => true;

  const workspacesPending = deferred<{ok: true; data: WorkspaceVO[]}>();
  const originalSessions = chatApi.fetchSessions;
  const originalWorkspaces = chatApi.fetchWorkspaces;
  const originalModels = chatApi.fetchModels;
  chatApi.fetchSessions = async () => ({ok: true, data: [SESSION]});
  chatApi.fetchWorkspaces = () => workspacesPending.promise;
  chatApi.fetchModels = async () => ({ok: true, data: []});

  const localSessions = ref<ChatSession[]>([]);
  const localWorkspaces = ref<WorkspaceVO[]>([]);
  try {
    const workspace = useChatWorkspace({
      localSessions,
      localModels: ref([]),
      localWorkspaces,
      localActiveWorkspaceId: ref<string | number | null>(null),
      initialListsSettled: ref(false),
      switchWorkspaceTo: async () => ({ok: true} as never),
      syncWorkspaceId: () => undefined,
      viewport: WIDE_VIEWPORT,
    });

    const loading = workspace.loadInitialData();
    await flushMicrotasks();
    assert.deepEqual(localSessions.value.map(s => s.id), [], '工作区未到齐前会话不许进分区');

    workspacesPending.resolve({ok: true, data: [WORKSPACE]});
    await loading;
    assert.deepEqual(localSessions.value.map(s => s.id), ['101']);
    assert.deepEqual(localWorkspaces.value.map(w => w.id), [7]);
  } finally {
    chatApi.fetchSessions = originalSessions;
    chatApi.fetchWorkspaces = originalWorkspaces;
    chatApi.fetchModels = originalModels;
  }
});

test('工作区列表加载失败必须可见报错，不能静默把会话留在历史对话', async () => {
  setActivePinia(createPinia());
  useUserConfigStore().load = async () => true;

  const originalSessions = chatApi.fetchSessions;
  const originalWorkspaces = chatApi.fetchWorkspaces;
  const originalModels = chatApi.fetchModels;
  chatApi.fetchSessions = async () => ({ok: true, data: [SESSION]});
  chatApi.fetchWorkspaces = async () => ({ok: false, error: '后端不可达'});
  chatApi.fetchModels = async () => ({ok: true, data: []});

  try {
    const workspace = useChatWorkspace({
      localSessions: ref<ChatSession[]>([]),
      localModels: ref([]),
      localWorkspaces: ref<WorkspaceVO[]>([]),
      localActiveWorkspaceId: ref<string | number | null>(null),
      initialListsSettled: ref(false),
      switchWorkspaceTo: async () => ({ok: true} as never),
      syncWorkspaceId: () => undefined,
      viewport: WIDE_VIEWPORT,
    });

    await workspace.loadInitialData();
    assert.notEqual(workspace.initLoadError.value, '', '工作区拉不到必须置可见失败态');
  } finally {
    chatApi.fetchSessions = originalSessions;
    chatApi.fetchWorkspaces = originalWorkspaces;
    chatApi.fetchModels = originalModels;
  }
});
