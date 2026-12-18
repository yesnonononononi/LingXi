import test from 'node:test';
import assert from 'node:assert/strict';
import {createRequire} from 'node:module';
import {ref, type ComputedRef, type Ref} from 'vue';

/**
 * 输入区协作身份（`useChatCollaboration`）的守护用例。
 *
 * <p>团队与单 Agent 现在是同一笔执行绑定写接口
 * （`PUT /session/{id}/execution-binding`）的两个维度：展示值恒由当前会话行派生，没有本地镜像。
 * 这里钉住四条：</p>
 * <ol>
 *   <li>选团队 / 选单 Agent 都是一笔整写，另一维同时清空（两者互斥，不出现并存态）；</li>
 *   <li>写成功后以服务端回值落回会话，徽标态跟着变；</li>
 *   <li>业务拒绝与网络失败都不改徽标态，并给出一次提示；</li>
 *   <li>新建团队走同一条写路径（否则徽标亮了、库里没绑）。</li>
 * </ol>
 */

const requireCjs = createRequire(import.meta.url);

interface ModuleStub {
  test: RegExp;
  exports: Record<string, unknown>;
}

const harness = requireCjs('./support/chatProcessHarness.cjs') as {
  loadFromSrc: (relative: string, options?: {moduleStubs?: ModuleStub[]}) => Record<string, unknown>;
};

/** 会话实体（只列执行绑定相关字段，模型等与用例无关）。 */
interface SessionRow {
  id: string;
  teamId: string | null;
  executorAgentId: string | null;
  permissionMode: string;
  submitMode: string;
}

interface CollaborationApi {
  selectedTeamId: ComputedRef<string | number | null>;
  selectedAgentId: ComputedRef<string | number | null>;
  bindingLocked: ComputedRef<boolean>;
  handleUpdateTeam: (teamId: string | number | null) => Promise<boolean>;
  handleUpdateAgent: (agentId: string | number | null) => Promise<boolean>;
  isTeamModalOpen: Ref<boolean>;
  openTeamModal: () => void;
  closeTeamModal: () => void;
  handleTeamCreated: (newTeamId?: number | string) => Promise<void>;
}

interface WriteCall {
  sessionId: string | number;
  binding: {teamId: string | null; executorAgentId: string | null; permissionMode: string};
}

interface Fixture {
  api: CollaborationApi;
  session: Ref<SessionRow | undefined>;
  writes: WriteCall[];
  notices: string[];
  setLocked: (locked: boolean) => void;
}

interface FixtureConfig {
  /** 宿主给的「换绑落到哪个会话」：null = 还没落库的草稿态。 */
  sessionId?: () => string | number | null;
  updateExecutionBinding?: (sessionId: string | number, binding: WriteCall['binding']) => Promise<unknown>;
}

/** 装配被测组合式：服务层 / 提示 / i18n 全部走桩，只看落库与失败回退。 */
function fixture(config: FixtureConfig = {}): Fixture {
  const writes: WriteCall[] = [];
  const notices: string[] = [];
  const lockedRef = ref(false);
  const session: Ref<SessionRow | undefined> = ref({
    id: '1001',
    teamId: '7',
    executorAgentId: null,
    permissionMode: 'APPROVAL_REQUIRED',
    submitMode: 'AUTO',
  });
  const updateExecutionBinding = config.updateExecutionBinding ?? (async (sessionId, binding) => {
    writes.push({sessionId, binding});
    return {code: 0, data: {...binding, id: sessionId, executorAgentIdName: null}};
  });
  const module = harness.loadFromSrc('composables/useChatCollaboration.ts', {
    moduleStubs: [
      {test: /services[\\/]session$/, exports: {SessionAPI: {updateExecutionBinding}}},
      {
        test: /services[\\/]interceptor$/,
        exports: {
          classifyResult: (result: unknown) => {
            const body = result as {code?: number} | null;
            return body && body.code !== 0 ? {rawMessage: '会话正在执行，不能更改执行设置'} : null;
          },
          resolveUserFacingMessage: (err: unknown, fallback: string) => {
            const apiError = err as {rawMessage?: string} | null;
            return apiError?.rawMessage || fallback;
          },
        },
      },
      {
        test: /composables[\\/]useConfirm$/,
        exports: {useConfirm: () => ({notice: (message: string) => { notices.push(message); }})},
      },
      {test: /i18n$/, exports: {t: (key: string) => key}},
    ],
  });
  const useChatCollaboration = module.useChatCollaboration as (options: {
    sessionId: () => string | number | null;
    session: () => SessionRow | undefined;
    bindingLocked: () => boolean;
    apply: (vo: SessionRow) => void;
  }) => CollaborationApi;
  const api = useChatCollaboration({
    sessionId: config.sessionId ?? (() => '1001'),
    session: () => session.value,
    bindingLocked: () => lockedRef.value,
    // 与 useChatView 的落库口径一致：服务端回值是权威，字段整笔覆盖。
    apply: vo => {
      const current = session.value;
      if (!current) return;
      session.value = {
        ...current,
        teamId: vo.teamId ?? null,
        executorAgentId: vo.executorAgentId ?? null,
        permissionMode: vo.permissionMode,
        submitMode: (vo as unknown as {submitMode?: string}).submitMode ?? current.submitMode,
      };
    },
  });
  return {
    api,
    session,
    writes,
    notices,
    setLocked: locked => {
      lockedRef.value = locked;
    },
  };
}

test('选团队：一笔整写（团队覆盖、单 Agent 清空），徽标态跟随会话行', async () => {
  const {api, session, writes, notices} = fixture();
  assert.equal(api.selectedTeamId.value, '7');

  const ok = await api.handleUpdateTeam(8);

  assert.equal(ok, true);
  assert.deepEqual(writes, [{
    sessionId: '1001',
    binding: {teamId: '8', executorAgentId: null, permissionMode: 'APPROVAL_REQUIRED'},
  }]);
  assert.equal(api.selectedTeamId.value, '8');
  assert.equal(session.value?.teamId, '8');
  assert.equal(notices.length, 0, '换绑成功不该弹提示');
});

test('选单 Agent：同一笔整写里清空团队，两维不并存', async () => {
  const {api, writes, notices} = fixture();

  await api.handleUpdateAgent(9);

  assert.deepEqual(writes, [{
    sessionId: '1001',
    binding: {teamId: null, executorAgentId: '9', permissionMode: 'APPROVAL_REQUIRED'},
  }]);
  assert.equal(api.selectedAgentId.value, '9');
  assert.equal(api.selectedTeamId.value, null);
  assert.equal(notices.length, 0);
});

test('退出团队：显式写 null，不残留旧绑定', async () => {
  const {api, writes} = fixture();

  await api.handleUpdateTeam(null);

  assert.deepEqual(writes, [{
    sessionId: '1001',
    binding: {teamId: null, executorAgentId: null, permissionMode: 'APPROVAL_REQUIRED'},
  }]);
  assert.equal(api.selectedTeamId.value, null);
});

test('业务拒绝或网络失败：徽标态保持会话当前值并提示，不留「界面说 A 队、实际跑 B 队」', async () => {
  const refused = fixture({
    updateExecutionBinding: async () => ({code: 500, errMsg: '本轮执行中不能换绑'}),
  });
  assert.equal(await refused.api.handleUpdateTeam(8), false);
  assert.equal(refused.api.selectedTeamId.value, '7', '业务拒绝不能把徽标改成新团队');
  assert.deepEqual(refused.notices, ['会话正在执行，不能更改执行设置']);

  const failed = fixture({
    updateExecutionBinding: async () => {
      throw new Error('network down');
    },
  });
  assert.equal(await failed.api.handleUpdateTeam(8), false);
  assert.equal(failed.api.selectedTeamId.value, '7', '网络失败同样不改徽标');
  assert.deepEqual(failed.notices, ['chat.input.bindingSaveFailed'], '没有后端文案时回落本地文案');
});

test('还没落库的会话：不发写请求', async () => {
  const {api, writes, notices} = fixture({sessionId: () => null});

  assert.equal(await api.handleUpdateTeam(8), false);

  assert.equal(writes.length, 0);
  assert.equal(notices.length, 0);
});

test('新建团队：收起弹窗并走同一条写路径', async () => {
  const {api, writes} = fixture();
  api.openTeamModal();
  assert.equal(api.isTeamModalOpen.value, true);

  await api.handleTeamCreated(9);

  assert.equal(api.isTeamModalOpen.value, false);
  assert.deepEqual(writes, [{
    sessionId: '1001',
    binding: {teamId: '9', executorAgentId: null, permissionMode: 'APPROVAL_REQUIRED'},
  }]);
  assert.equal(api.selectedTeamId.value, '9');
});

test('锁定判据由宿主注入：同一份值原样透出给三个控件组', () => {
  const {api, setLocked} = fixture();

  assert.equal(api.bindingLocked.value, false);
  setLocked(true);
  assert.equal(api.bindingLocked.value, true, '运行中 / 提交在途时锁定执行绑定');
});
