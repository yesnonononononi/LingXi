import test from 'node:test';
import assert from 'node:assert/strict';
import {createRequire} from 'node:module';
import {computed, ref, type ComputedRef, type Ref} from 'vue';
import type {ChatSession, SessionVO} from '../src/types/chat';

/**
 * 执行绑定会话级隔离（前端侧）的守护用例。
 *
 * <p>钉住的是 §7 S3 的六条：派生值跟随会话、新建会话不携带 `teamId`、删掉当前会话后新建仍不带
 * 绑定、锁定判据（运行中 / 提交在途）、写失败清槽回到会话当前值、切会话作废在途写。
 * 全部走真实组合式（只桩服务层与提示层），因为这几条的可信来源就是「同一份实现跑出来」。</p>
 */

const requireCjs = createRequire(import.meta.url);

interface ModuleStub {
  test: RegExp;
  exports: Record<string, unknown>;
}

interface Harness {
  loadFromSrc: (relative: string, options?: {moduleStubs?: ModuleStub[]}) => Record<string, unknown>;
}

const harness = requireCjs('./support/chatProcessHarness.cjs') as Harness;

interface BindingView {
  teamId: string | null;
  executorAgentId: string | null;
  permissionMode: string;
}

interface BindingApi {
  bindings: ComputedRef<BindingView>;
  display: (field: 'teamId' | 'executorAgentId' | 'permissionMode') => string | null;
  displayPermissionMode: ComputedRef<string>;
  displayChatMode: ComputedRef<string>;
  saveBinding: (patch: Partial<BindingView>) => Promise<boolean>;
  saveSubmitMode: (mode: string) => Promise<boolean>;
}

interface WriteResult {
  code: number;
  errMsg?: string;
  data?: unknown;
}

interface WriteRecord {
  kind: 'binding' | 'submitMode';
  sessionId: string | number;
  payload: unknown;
}

/** 一条会话行（只列执行绑定相关字段）。 */
function sessionRow(id: string, overrides: Partial<ChatSession> = {}): ChatSession {
  return {
    id,
    title: id,
    messages: [],
    activeTools: [],
    teamId: '11',
    executorAgentId: '21',
    permissionMode: 'APPROVAL_REQUIRED',
    submitMode: 'AUTO',
    runStatus: 'IDLE',
    ...overrides,
  } as ChatSession;
}

interface BindingFixture {
  api: BindingApi;
  activeId: Ref<string | null>;
  sessions: Ref<ChatSession[]>;
}

interface BindingFixtureConfig {
  sessions?: ChatSession[];
  respondBinding?: (sessionId: string | number, binding: BindingView) => Promise<WriteResult>;
  respondSubmitMode?: (sessionId: string | number, mode: string) => Promise<WriteResult>;
}

/** 装配被测组合式：服务层 / 提示 / i18n 走桩，会话实体给真实响应式数组（派生值靠它失效）。 */
function bindingFixture(config: BindingFixtureConfig = {}): BindingFixture & {writes: WriteRecord[]; notices: string[]} {
  const writes: WriteRecord[] = [];
  const notices: string[] = [];
  const sessions: Ref<ChatSession[]> = ref(config.sessions ?? [sessionRow('1001')]);
  const activeId: Ref<string | null> = ref(sessions.value[0]?.id ?? null);
  const respondBinding = config.respondBinding ?? (async (sessionId, binding) => {
    writes.push({kind: 'binding', sessionId, payload: binding});
    return {code: 0, data: {id: sessionId, ...binding}};
  });
  const respondSubmitMode = config.respondSubmitMode ?? (async (sessionId, mode) => {
    writes.push({kind: 'submitMode', sessionId, payload: mode});
    return {code: 0, data: {id: sessionId, submitMode: mode}};
  });
  const module = harness.loadFromSrc('composables/useSessionExecutionBinding.ts', {
    moduleStubs: [
      {
        test: /services[\\/]session$/,
        exports: {SessionAPI: {updateExecutionBinding: respondBinding, updateSubmitMode: respondSubmitMode}},
      },
      {
        test: /services[\\/]interceptor$/,
        exports: {
          classifyResult: (result: unknown) => {
            const body = result as {code?: number; errMsg?: string} | null;
            return body && body.code !== 0 ? {rawMessage: body.errMsg} : null;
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
  const useSessionExecutionBinding = module.useSessionExecutionBinding as (options: {
    session: () => ChatSession | undefined;
    apply: (vo: SessionVO) => void;
  }) => BindingApi;
  const api = useSessionExecutionBinding({
    session: () => sessions.value.find(item => item.id === activeId.value),
    // 与 useChatView 的落库口径一致：只有同一会话才落回。
    apply: vo => {
      const target = sessions.value.find(item => item.id === String(vo.id));
      if (!target) return;
      target.teamId = vo.teamId ?? null;
      target.executorAgentId = vo.executorAgentId ?? null;
      target.permissionMode = vo.permissionMode as ChatSession['permissionMode'];
      target.submitMode = vo.submitMode;
    },
  });
  return {api, activeId, sessions, writes, notices};
}

test('① 两个会话的绑定各自独立：切会话后展示值与模式徽标全跟随', () => {
  const {api, activeId} = bindingFixture({
    sessions: [
      sessionRow('1001', {teamId: '11', executorAgentId: null, permissionMode: 'APPROVAL_REQUIRED', submitMode: 'AUTO'}),
      sessionRow('1002', {teamId: null, executorAgentId: '22', permissionMode: 'FULL_ACCESS', submitMode: 'PLAN'}),
    ],
  });

  assert.equal(api.display('teamId'), '11');
  assert.equal(api.display('executorAgentId'), null);
  assert.equal(api.displayPermissionMode.value, 'APPROVAL_REQUIRED');
  assert.equal(api.displayChatMode.value, 'auto');

  activeId.value = '1002';

  assert.equal(api.display('teamId'), null, '切会话后不得残留上一个会话的团队');
  assert.equal(api.display('executorAgentId'), '22');
  assert.equal(api.displayPermissionMode.value, 'FULL_ACCESS');
  assert.equal(api.displayChatMode.value, 'plan');
});

test('② 新建会话的请求体只带 name 与 workspaceId：团队不再随创建下发', async () => {
  const bodies: Array<Record<string, unknown>> = [];
  const module = harness.loadFromSrc('composables/useDraftSession.ts', {
    moduleStubs: [
      {
        test: /services[\\/]session$/,
        exports: {
          SessionAPI: {create: async (body: Record<string, unknown>) => {
            bodies.push(body);
            return {code: 1, data: {id: '2001', name: '', workspaceId: 3}};
          }},
        },
      },
      {
        test: /services[\\/]interceptor$/,
        exports: {resolveUserFacingMessage: (_result: unknown, fallback: string) => fallback},
      },
      {test: /i18n$/, exports: {t: (key: string) => key}},
    ],
  });
  const useDraftSession = module.useDraftSession as (options: {
    localSessions: Ref<ChatSession[]>;
    localActiveId: Ref<string | null>;
    localActiveWorkspaceId: Ref<string | number | null>;
  }) => {ensureDraftSession: (workspaceId?: string | number | null) => Promise<{ok: boolean}>};

  const localSessions: Ref<ChatSession[]> = ref([sessionRow('1001', {teamId: '11'})]);
  const draft = useDraftSession({localSessions, localActiveId: ref('1001'), localActiveWorkspaceId: ref(3)});
  const result = await draft.ensureDraftSession();

  assert.equal(result.ok, true);
  assert.equal(bodies.length, 1);
  assert.deepEqual(Object.keys(bodies[0]).sort(), ['name', 'workspaceId'],
    '新建会话不得携带 teamId / 任何执行绑定：绑定是会话行的事实，不是创建入参');
});

test('③ 当前会话被删掉后再新建：请求体同样不含绑定，新行改为无团队', async () => {
  const bodies: Array<Record<string, unknown>> = [];
  const module = harness.loadFromSrc('composables/useDraftSession.ts', {
    moduleStubs: [
      {
        test: /services[\\/]session$/,
        exports: {
          SessionAPI: {create: async (body: Record<string, unknown>) => {
            bodies.push(body);
            return {code: 1, data: {id: '3001', name: '', workspaceId: 3}};
          }},
        },
      },
      {
        test: /services[\\/]interceptor$/,
        exports: {resolveUserFacingMessage: (_result: unknown, fallback: string) => fallback},
      },
      {test: /i18n$/, exports: {t: (key: string) => key}},
    ],
  });
  const useDraftSession = module.useDraftSession as (options: {
    localSessions: Ref<ChatSession[]>;
    localActiveId: Ref<string | null>;
    localActiveWorkspaceId: Ref<string | number | null>;
  }) => {ensureDraftSession: (workspaceId?: string | number | null) => Promise<{ok: boolean; sessionId: string}>};

  // 选过团队的会话已被清空（列表与当前会话都空），此时新建不得把它带过去。
  const localSessions: Ref<ChatSession[]> = ref([]);
  const draft = useDraftSession({localSessions, localActiveId: ref(null), localActiveWorkspaceId: ref(3)});
  const result = await draft.ensureDraftSession();

  assert.equal(result.ok, true);
  assert.ok(!('teamId' in bodies[0]), '清空当前会话后新建同样不得携带 teamId');
  assert.equal(localSessions.value[0]?.teamId ?? null, null, '新会话行没有团队');
});

test('④ 锁定判据：运行中（含挂起）与提交在途都锁，空闲放行', () => {
  const module = harness.loadFromSrc('composables/useExecutionBindingLock.ts');
  const useExecutionBindingLock = module.useExecutionBindingLock as (options: {
    session: () => ChatSession | undefined;
    isSubmitting: () => boolean;
  }) => {bindingLocked: ComputedRef<boolean>};

  const current: Ref<ChatSession | undefined> = ref(sessionRow('1001', {runStatus: 'IDLE'}));
  const submitting = ref(false);
  const {bindingLocked} = useExecutionBindingLock({
    session: () => current.value,
    isSubmitting: () => submitting.value,
  });

  assert.equal(bindingLocked.value, false, '空闲且无在途提交时不锁');
  current.value = sessionRow('1001', {runStatus: 'RUNNING'});
  assert.equal(bindingLocked.value, true, '会话运行中必须锁（与后端闸门同口径）');
  current.value = sessionRow('1001', {runStatus: 'SUSPENDED'});
  assert.equal(bindingLocked.value, true, '挂起待审批也算未结束');
  current.value = sessionRow('1001', {runStatus: 'IDLE'});
  submitting.value = true;
  assert.equal(bindingLocked.value, true, '受理在途时后端还没置成进行中，这段窗口必须锁');
});

test('⑤ 写接口返回非成功码：显示回到会话当前值，并给一次提示', async () => {
  const fixture = bindingFixture({
    sessions: [sessionRow('1001', {teamId: '11'})],
    respondBinding: async () => ({code: 500, errMsg: '会话正在执行'}),
  });

  const ok = await fixture.api.saveBinding({teamId: '12'});

  assert.equal(ok, false, '业务拒绝必须判成失败：HTTP 200 + 非成功码不是成功');
  assert.equal(fixture.api.display('teamId'), '11', '槽已清空，显示回到会话当前值');
  assert.deepEqual(fixture.notices, ['会话正在执行'], '拒绝理由来自后端，原样透出');
});

test('⑥ 切会话作废在途写：A 的迟到响应不会污染 B', async () => {
  let releaseA: (value: WriteResult) => void = () => {};
  const fixture = bindingFixture({
    sessions: [
      sessionRow('1001', {teamId: '11'}),
      sessionRow('1002', {teamId: '31'}),
    ],
    respondBinding: async (sessionId, binding) => {
      if (sessionId === '1001') {
        return await new Promise<WriteResult>(resolve => {
          releaseA = resolve;
        });
      }
      return {code: 0, data: {id: sessionId, ...binding}};
    },
  });

  const pendingWrite = fixture.api.saveBinding({teamId: '12'});
  assert.equal(fixture.api.display('teamId'), '12', '在途期间先点亮新值');

  fixture.activeId.value = '1002';
  assert.equal(fixture.api.display('teamId'), '31', 'B 显示自己的团队，不受 A 的在途槽影响');

  releaseA({code: 0, data: {id: '1001', teamId: '12', executorAgentId: null, permissionMode: 'APPROVAL_REQUIRED'}});
  assert.equal(await pendingWrite, true);

  assert.equal(fixture.api.display('teamId'), '31', 'A 的迟到响应只落回 A 那一行，B 不受影响');
  assert.equal(fixture.sessions.value.find(item => item.id === '1002')?.teamId, '31');
});
