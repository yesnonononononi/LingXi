import test from 'node:test';
import assert from 'node:assert/strict';
import {createRequire} from 'node:module';
import {ref, type ComputedRef, type Ref} from 'vue';

/**
 * 输入区协作身份落库契约（`useChatCollaboration`）的守护用例。
 *
 * <p>缘起（2026-12-18）：侧栏对话面板的输入区没有接协作回显 —— 侧栏会话创建时继承了来源会话的
 * `team_id`（后端 `SideChatServiceImpl`），后端按团队跑，输入框却既不显示协作徽标、选团队也发不出去。
 * 落库实现收在同一个组合式里，主视图与侧栏共用；它一松，两边一起撒谎。这里钉住四条：</p>
 * <ol>
 *   <li>有落库会话：选团队 → `bindTeam(会话, 团队)`，徽标态跟着变；</li>
 *   <li>业务拒绝（HTTP 200 + 非成功码）与网络失败都回滚徽标态并给出提示；</li>
 *   <li>没有落库会话：只留本地选中，不发请求；</li>
 *   <li>新建团队走同一条绑定路径（否则徽标亮了、库里没绑）。</li>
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

interface CollaborationApi {
  selectedTeamId: Ref<string | number | null>;
  selectedAgentId: ComputedRef<string | number | null>;
  teamSwitchLocked: ComputedRef<boolean>;
  handleUpdateTeam: (teamId: string | number | null) => Promise<void>;
  handleUpdateAgent: (agentId: string | number | null) => void;
  isTeamModalOpen: Ref<boolean>;
  openTeamModal: () => void;
  closeTeamModal: () => void;
  handleTeamCreated: (newTeamId?: number | string) => Promise<void>;
}

interface BindCall {
  sessionId: string | number;
  teamId: string | number | null;
}

interface Fixture {
  api: CollaborationApi;
  bindCalls: BindCall[];
  notices: string[];
  patches: Array<{key: string; value: unknown}>;
}

interface FixtureConfig {
  /** 宿主给的「换绑落到哪个会话」：null = 还没落库的草稿态。 */
  sessionId?: () => string | number | null;
  bindTeam?: (sessionId: string | number, teamId: string | number | null) => Promise<unknown>;
}

/** 装配被测组合式：服务层 / 提示 / 用户配置 / i18n 全部走桩，只看落库与回滚。 */
function fixture(config: FixtureConfig = {}): Fixture {
  const bindCalls: BindCall[] = [];
  const notices: string[] = [];
  const patches: Array<{key: string; value: unknown}> = [];
  const lockRef = ref(false);
  const bindTeam = config.bindTeam ?? (async (sessionId, teamId) => {
    bindCalls.push({sessionId, teamId});
    return {code: 0};
  });
  const module = harness.loadFromSrc('composables/useChatCollaboration.ts', {
    moduleStubs: [
      {test: /services[\\/]session$/, exports: {SessionAPI: {bindTeam}}},
      {
        test: /services[\\/]interceptor$/,
        exports: {
          classifyResult: (result: unknown) => {
            const body = result as {code?: number} | null;
            return body && body.code !== 0 ? {rawMessage: '执行中不能换绑'} : null;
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
      {
        test: /stores[\\/]userConfigStore$/,
        exports: {
          useUserConfigStore: () => ({
            agentId: null,
            patch: async (key: string, value: unknown) => { patches.push({key, value}); },
          }),
        },
      },
      {test: /i18n$/, exports: {t: (key: string) => key}},
    ],
  });
  const useChatCollaboration = module.useChatCollaboration as (options: {
    sessionId: () => string | number | null;
    isLocked: () => boolean;
  }) => CollaborationApi;
  const api = useChatCollaboration({
    sessionId: config.sessionId ?? (() => '1001'),
    isLocked: () => lockRef.value,
  });
  return {api, bindCalls, notices, patches};
}

test('选团队：落库到当前会话，徽标态跟着变', async () => {
  const {api, bindCalls, notices} = fixture();
  api.selectedTeamId.value = 7;

  await api.handleUpdateTeam(8);

  assert.deepEqual(bindCalls, [{sessionId: '1001', teamId: 8}]);
  assert.equal(api.selectedTeamId.value, 8);
  assert.equal(notices.length, 0, '换绑成功不该弹提示');
});

test('换绑被拒或请求失败：徽标态保持原团队并提示，不留「界面说 A 队、实际跑 B 队」', async () => {
  const refused = fixture({bindTeam: async () => ({code: 500, errMsg: '本轮执行中不能换绑'})});
  refused.api.selectedTeamId.value = 7;
  await refused.api.handleUpdateTeam(8);
  assert.equal(refused.api.selectedTeamId.value, 7, '业务拒绝不能把徽标改成新团队');
  assert.deepEqual(refused.notices, ['执行中不能换绑']);

  const failed = fixture({bindTeam: async () => { throw new Error('network down'); }});
  failed.api.selectedTeamId.value = 7;
  await failed.api.handleUpdateTeam(8);
  assert.equal(failed.api.selectedTeamId.value, 7, '网络失败同样不改徽标');
  assert.deepEqual(failed.notices, ['chat.team.errSwitchTeam'], '没有后端文案时回落本地文案');
});

test('还没落库的会话：选中只留本地，不发 bindTeam', async () => {
  const {api, bindCalls, notices} = fixture({sessionId: () => null});

  await api.handleUpdateTeam(8);

  assert.equal(bindCalls.length, 0);
  assert.equal(api.selectedTeamId.value, 8);
  assert.equal(notices.length, 0);
});

test('新建团队：收起弹窗并走同一条绑定路径', async () => {
  const {api, bindCalls} = fixture();
  api.openTeamModal();
  assert.equal(api.isTeamModalOpen.value, true);

  await api.handleTeamCreated(9);

  assert.equal(api.isTeamModalOpen.value, false);
  assert.deepEqual(bindCalls, [{sessionId: '1001', teamId: 9}]);
  assert.equal(api.selectedTeamId.value, 9);
});

test('单 Agent：选与解绑都写全局配置，解绑显式带 null', () => {
  const {api, patches} = fixture();

  api.handleUpdateAgent(9);
  api.handleUpdateAgent(null);

  assert.deepEqual(patches, [
    {key: 'agentId', value: '9'},
    {key: 'agentId', value: null},
  ]);
});
